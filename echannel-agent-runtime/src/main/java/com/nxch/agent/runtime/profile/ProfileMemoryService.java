package com.nxch.agent.runtime.profile;

import com.nxch.agent.core.runtime.MemoryChange;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * 用户画像应用服务：身份边界、显式命令、容量/敏感校验、存储降级与中文回执。
 *
 * <p>本服务不调用模型、不暴露画像写工具；只处理当前用户原始消息中的确定性指令。
 * 所有日志只记录 action/field/result/匿名状态，不记录画像正文。</p>
 */
@Service
@Slf4j
public class ProfileMemoryService {

    private final ProfileMemoryProperties properties;
    private final ObjectProvider<UserProfileMemoryStore> storeProvider;
    private final ProfileMemoryCommandParser parser;
    private final ProfileSensitiveGuard sensitiveGuard;

    public ProfileMemoryService(ProfileMemoryProperties properties,
                                ObjectProvider<UserProfileMemoryStore> storeProvider,
                                ProfileMemoryCommandParser parser,
                                ProfileSensitiveGuard sensitiveGuard) {
        this.properties = properties;
        this.storeProvider = storeProvider;
        this.parser = parser;
        this.sensitiveGuard = sensitiveGuard;
    }

    public boolean enabled() {
        return properties.isEnabled();
    }

    public boolean anonymous(String userId) {
        return ProfileUserKeys.isAnonymous(userId);
    }

    public Optional<UserProfileMemoryStore> store() {
        return Optional.ofNullable(storeProvider.getIfAvailable());
    }

    /** REST/注入读取：关闭、匿名或存储异常均返回空快照，不阻断主流程。 */
    public UserProfileMemory loadForRead(String userId) {
        if (!enabled() || anonymous(userId)) {
            return UserProfileMemory.empty(ProfileUserKeys.normalize(userId));
        }
        UserProfileMemoryStore store = storeProvider.getIfAvailable();
        if (store == null) {
            return UserProfileMemory.empty(ProfileUserKeys.normalize(userId));
        }
        try {
            return store.load(ProfileUserKeys.normalize(userId))
                    .orElseGet(() -> UserProfileMemory.empty(userId));
        } catch (RuntimeException e) {
            log.warn("画像读取失败，按空画像继续 userIdHash={} store={} reason={}",
                    ProfileUserKeys.redisSuffix(userId), store.type(), e.getClass().getSimpleName());
            return UserProfileMemory.empty(userId);
        }
    }

    /** 对话预处理结果：纯管理句可直接返回；混合句继续原 Agent，并携带已提交变更。 */
    public TurnResult handleTurn(String userId, String rawInput) {
        if (!enabled()) {
            return TurnResult.none();
        }
        ProfileMemoryCommandParser.Command command = parser.parse(rawInput);
        if (!command.present()) {
            return TurnResult.none();
        }
        if (anonymous(userId)) {
            String reply = switch (command.type()) {
                case QUERY -> "当前是未识别的共享访客身份，我不会保存或展示跨会话的长期记忆；登录或由网关注入用户标识后即可使用。";
                case CLEAR, DELETE, SAVE -> "当前是未识别的共享访客身份，长期记忆不会写入或删除；登录或由网关注入用户标识后即可使用。";
                default -> null;
            };
            log.info("profile.memory action={} result=anonymous_denied", command.type());
            return new TurnResult(List.of(), reply, command.pure(), false);
        }
        UserProfileMemoryStore store = storeProvider.getIfAvailable();
        if (store == null) {
            return new TurnResult(List.of(), "长期记忆功能暂不可用，本次没有保存；你的问题仍可继续。",
                    command.pure(), true);
        }
        try {
            return switch (command.type()) {
                case QUERY -> queryTurn(userId, store, command);
                case SAVE -> saveTurn(userId, store, command);
                case DELETE -> deleteTurn(userId, store, command);
                case CLEAR -> clearTurn(userId, store, command);
                default -> TurnResult.none();
            };
        } catch (ProfileMemoryValidationException e) {
            log.info("profile.memory action={} field={} result=rejected", command.type(),
                    command.field() == null ? command.requestedField() : command.field().code());
            return new TurnResult(List.of(), e.getMessage(), command.pure(), false);
        } catch (RuntimeException e) {
            log.warn("profile.memory action={} result=store_failed reason={}",
                    command.type(), e.getClass().getSimpleName());
            return new TurnResult(List.of(), "长期记忆这次没能保存成功，你的问题仍可继续；可以稍后再试。",
                    command.pure(), true);
        }
    }

    /** REST 单条删除；field 必须是有效字段。成功返回删除后的最新快照。 */
    public Snapshot deleteField(String userId, String fieldCode) {
        if (!enabled() || anonymous(userId)) {
            return snapshot(userId);
        }
        ProfileField field = ProfileField.fromCode(fieldCode)
                .orElseThrow(() -> new ProfileMemoryValidationException("删除目标不是有效的长期记忆字段"));
        UserProfileMemoryStore store = requiredStore();
        String normalizedUser = ProfileUserKeys.normalize(userId);
        store.merge(normalizedUser, memory -> {
            if (!memory.facts().containsKey(field.code())) {
                return memory;
            }
            return memory.withoutField(field.code());
        });
        log.info("profile.memory action=DELETE field={} result=ok", field.code());
        return snapshot(normalizedUser);
    }

    /** REST 清空全部；all=true 由 Controller 校验后调用。成功返回清空后的最新快照。 */
    public Snapshot clearAll(String userId) {
        if (!enabled() || anonymous(userId)) {
            return snapshot(userId);
        }
        UserProfileMemoryStore store = requiredStore();
        String normalizedUser = ProfileUserKeys.normalize(userId);
        store.merge(normalizedUser, UserProfileMemory::cleared);
        log.info("profile.memory action=CLEAR result=ok");
        return snapshot(normalizedUser);
    }

    public Snapshot snapshot(String userId) {
        UserProfileMemory memory = loadForRead(userId);
        boolean anonymous = anonymous(userId);
        List<FactView> facts = memory.facts().values().stream()
                .sorted(Comparator.comparing(ProfileFact::field))
                .map(fact -> new FactView(fact.field(),
                        ProfileField.fromCode(fact.field()).map(ProfileField::label).orElse(fact.field()),
                        fact.value(), fact.updatedAt()))
                .toList();
        Instant updatedAt = facts.isEmpty() ? null : memory.updatedAt();
        return new Snapshot(enabled(), anonymous, facts, updatedAt);
    }

    private TurnResult queryTurn(String userId, UserProfileMemoryStore store,
                                 ProfileMemoryCommandParser.Command command) {
        UserProfileMemory memory = store.load(userId).orElseGet(() -> UserProfileMemory.empty(userId));
        if (command.field() != null) {
            ProfileFact fact = memory.facts().get(command.field().code());
            String text = fact == null
                    ? "我目前没有保存你的「" + command.field().label() + "」长期信息。"
                    : "你让我长期记住的「" + command.field().label() + "」是：" + fact.value() + "。";
            return new TurnResult(List.of(), text, command.pure(), false);
        }
        if (memory.facts().isEmpty()) {
            return new TurnResult(List.of(), "我目前没有保存你的长期背景。你可以说「记住我的职业是……」。",
                    command.pure(), false);
        }
        return new TurnResult(List.of(), "你让我长期记住的背景如下：\n" + renderList(memory),
                command.pure(), false);
    }

    private TurnResult saveTurn(String userId, UserProfileMemoryStore store,
                                ProfileMemoryCommandParser.Command command) {
        ProfileField field = command.field();
        String value = normalizeValue(field, command.value());
        validateCapacityAndSensitive(field, value);
        String normalizedUser = ProfileUserKeys.normalize(userId);
        boolean[] existed = {false};
        UserProfileMemory updated = store.merge(normalizedUser, memory -> {
            existed[0] = memory.facts().containsKey(field.code());
            if (!existed[0] && memory.facts().size() >= properties.getMaxFacts()) {
                throw new ProfileMemoryValidationException(
                        "长期记忆最多保存 " + properties.getMaxFacts() + " 条，请先删除不需要的条目");
            }
            return memory.withFact(ProfileFact.explicit(field.code(), value));
        });
        String action = existed[0] ? MemoryChange.UPDATED : MemoryChange.SAVED;
        MemoryChange change = new MemoryChange(action, field.code(), field.label(), value);
        String receipt = (existed[0] ? "已更新你的" : "已记住你的") + field.label() + "：" + value + "。";
        log.info("profile.memory action={} field={} result=ok", action, field.code());
        return new TurnResult(List.of(change), receipt, command.pure(), false);
    }

    private TurnResult deleteTurn(String userId, UserProfileMemoryStore store,
                                  ProfileMemoryCommandParser.Command command) {
        if (command.field() == null) {
            throw new ProfileMemoryValidationException("请说明要删除的具体内容，例如「忘记我的职业」");
        }
        ProfileField field = command.field();
        String normalizedUser = ProfileUserKeys.normalize(userId);
        boolean[] existed = {false};
        store.merge(normalizedUser, memory -> {
            existed[0] = memory.facts().containsKey(field.code());
            return existed[0] ? memory.withoutField(field.code()) : memory;
        });
        if (!existed[0]) {
            return new TurnResult(List.of(), "我目前没有保存你的「" + field.label() + "」，无需删除。",
                    command.pure(), false);
        }
        MemoryChange change = new MemoryChange(MemoryChange.DELETED, field.code(), field.label(), null);
        return new TurnResult(List.of(change), "已删除你的「" + field.label() + "」长期记忆。",
                command.pure(), false);
    }

    private TurnResult clearTurn(String userId, UserProfileMemoryStore store,
                                 ProfileMemoryCommandParser.Command command) {
        String normalizedUser = ProfileUserKeys.normalize(userId);
        int[] count = {0};
        store.merge(normalizedUser, memory -> {
            count[0] = memory.facts().size();
            return count[0] == 0 ? memory : memory.cleared();
        });
        String text = count[0] == 0
                ? "我目前没有保存你的长期记忆。"
                : "已清空关于你的全部长期记忆，之后的新会话不会再引用这些内容。";
        List<MemoryChange> changes = count[0] == 0
                ? List.of()
                : List.of(new MemoryChange(MemoryChange.CLEARED, null, "全部长期记忆", null));
        return new TurnResult(changes, text, command.pure(), false);
    }

    private String normalizeValue(ProfileField field, String raw) {
        String value = raw == null ? "" : raw.strip();
        if (field == ProfileField.TECH_STACK) {
            String[] parts = value.split("[,，、;；/\\n]+");
            List<String> items = new ArrayList<>();
            for (String part : parts) {
                String item = part.strip();
                if (!item.isBlank() && items.stream().noneMatch(existing -> existing.equalsIgnoreCase(item))) {
                    items.add(item);
                }
            }
            if (items.size() > properties.getMaxTechStackItems()) {
                throw new ProfileMemoryValidationException(
                        "技术栈最多保存 " + properties.getMaxTechStackItems() + " 项，请精简后再保存");
            }
            value = String.join("、", items);
        }
        if (value.length() > properties.getMaxValueChars()) {
            throw new ProfileMemoryValidationException(
                    "单条记忆不能超过 " + properties.getMaxValueChars() + " 字，请精简后再保存");
        }
        if (value.getBytes().length > properties.getMaxSerializedBytes()) {
            throw new ProfileMemoryValidationException("这条记忆体积过大，请精简后再保存");
        }
        return value;
    }

    private void validateCapacityAndSensitive(ProfileField field, String value) {
        sensitiveGuard.rejectReason(value).ifPresent(reason -> {
            throw new ProfileMemoryValidationException(reason);
        });
        if (field == ProfileField.WORK_CONTEXT && value.length() > properties.getMaxValueChars()) {
            throw new ProfileMemoryValidationException(
                    "工作背景单条不能超过 " + properties.getMaxValueChars() + " 字");
        }
    }

    private UserProfileMemoryStore requiredStore() {
        UserProfileMemoryStore store = storeProvider.getIfAvailable();
        if (store == null) {
            throw new ProfileMemoryStorageException("画像存储未装配", null);
        }
        return store;
    }

    private String renderList(UserProfileMemory memory) {
        StringBuilder sb = new StringBuilder();
        for (ProfileFact fact : memory.facts().values()) {
            String label = ProfileField.fromCode(fact.field()).map(ProfileField::label).orElse(fact.field());
            sb.append("- ").append(label).append("：").append(fact.value()).append('\n');
        }
        return sb.toString().strip();
    }

    /** 对话处理结果。 */
    public record TurnResult(List<MemoryChange> changes, String replyText, boolean pureCommand,
                             boolean failure) {

        public static TurnResult none() {
            return new TurnResult(List.of(), null, false, false);
        }

        public boolean handled() {
            return replyText != null;
        }
    }

    /** REST 快照。 */
    public record Snapshot(boolean enabled, boolean anonymous, List<FactView> facts, Instant updatedAt) {
    }

    /** REST 单条事实视图。 */
    public record FactView(String field, String label, String value, Instant updatedAt) {
    }

    /** 供需要按字段顺序渲染的组件使用。 */
    public static Map<String, String> orderedLabels() {
        Map<String, String> labels = new LinkedHashMap<>();
        for (ProfileField field : ProfileField.values()) {
            labels.put(field.code(), field.label());
        }
        return Map.copyOf(labels);
    }
}

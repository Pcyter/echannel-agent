package com.nxch.agent.runtime.conversation;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.nxch.agent.runtime.config.ConversationProperties;
import com.nxch.agent.core.conversation.AssistantSnapshot;
import com.nxch.agent.core.conversation.ConversationHistoryStore;
import com.nxch.agent.core.conversation.ConversationNotFoundException;
import com.nxch.agent.core.conversation.ConversationPage;
import com.nxch.agent.core.conversation.ConversationSummary;
import com.nxch.agent.core.conversation.ConversationTitles;
import com.nxch.agent.core.conversation.ConversationTurn;
import com.nxch.agent.core.guard.DefaultMasker;
import com.nxch.agent.core.guard.Masker;
import com.nxch.agent.core.runtime.Evidence;
import com.nxch.agent.core.session.SessionMessage;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * Redis 对话历史存储：索引（ZSET）+ 摘要（HASH）+ 轮次（LIST）三个键空间。
 *
 * <p>与运行时 {@code SessionStore} 分开：这里保留 7 天、可浏览、可重命名与删除，
 * 单条轮次超过 32KB 时丢弃依据明细以控制体积。Redis 不可用时列表降级为空，
 * 写入失败只告警，不影响对话主链路。</p>
 */
@Component
@Slf4j
public class RedisConversationHistoryStore implements ConversationHistoryStore {

    static final String IDX_PREFIX = "nxch:agent:conv:idx:";
    static final String META_PREFIX = "nxch:agent:conv:meta:";
    static final String TURN_PREFIX = "nxch:agent:conv:turn:";
    static final int MAX_TURN_BYTES = 32 * 1024;
    static final int MAX_PAGE_SIZE = 50;
    static final int DEFAULT_PAGE_SIZE = 20;
    private static final int TITLE_CODE_POINTS = 30;

    private static final ObjectMapper MAPPER = new ObjectMapper()
            .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false)
            .configure(DeserializationFeature.READ_UNKNOWN_ENUM_VALUES_AS_NULL, true);

    private final StringRedisTemplate redis;
    private final ConversationProperties properties;
    private final Duration retention;
    private final Masker masker;

    public RedisConversationHistoryStore(StringRedisTemplate redis, ConversationProperties properties) {
        this(redis, properties, new DefaultMasker());
    }

    @Autowired
    public RedisConversationHistoryStore(StringRedisTemplate redis, ConversationProperties properties,
                                         Masker masker) {
        this.redis = redis;
        this.properties = properties;
        this.masker = masker == null ? new DefaultMasker() : masker;
        this.retention = properties.retention();
        log.info("对话历史已启用：保留 {} 天，每用户最多 {} 个会话，每会话最多 {} 轮",
                properties.getRetentionDays(), properties.getMaxSessions(), properties.getMaxTurns());
    }

    @Override
    public ConversationPage page(String userId, int limit, Long before) {
        int size = limit <= 0 ? DEFAULT_PAGE_SIZE : Math.min(limit, MAX_PAGE_SIZE);
        String idxKey = idxKey(userId);
        String metaKey = metaKey(userId);
        try {
            double max = before == null ? Double.POSITIVE_INFINITY : before - 1;
            Set<String> found = redis.opsForZSet()
                    .reverseRangeByScore(idxKey, Double.NEGATIVE_INFINITY, max, 0, size);
            if (found == null || found.isEmpty()) {
                return new ConversationPage(List.of(), true, null);
            }
            List<String> ids = new ArrayList<>(found);
            List<Object> raws = redis.opsForHash().multiGet(metaKey, new ArrayList<Object>(ids));
            long now = System.currentTimeMillis();
            List<ConversationSummary> items = new ArrayList<>();
            for (int i = 0; i < ids.size(); i++) {
                String sessionId = ids.get(i);
                Object raw = raws == null || i >= raws.size() ? null : raws.get(i);
                MetaJson meta = decodeMeta(raw == null ? null : String.valueOf(raw));
                if (meta == null || expired(meta.updatedAt(), now)) {
                    evict(userId, metaKey, idxKey, sessionId);
                    continue;
                }
                items.add(toSummary(sessionId, meta));
            }
            Long nextBefore = null;
            if (ids.size() == size) {
                Double score = redis.opsForZSet().score(idxKey, ids.get(ids.size() - 1));
                nextBefore = score == null ? null : score.longValue();
            }
            return new ConversationPage(items, true, items.isEmpty() ? null : nextBefore);
        } catch (DataAccessException e) {
            log.warn("历史会话列表读取失败，按不可用降级", e);
            return ConversationPage.unavailable();
        }
    }

    @Override
    public Optional<ConversationSummary> summary(String userId, String sessionId) {
        MetaJson meta = validMeta(userId, sessionId);
        return meta == null ? Optional.empty() : Optional.of(toSummary(sessionId, meta));
    }

    @Override
    public List<ConversationTurn> load(String userId, String sessionId) {
        if (validMeta(userId, sessionId) == null) {
            throw new ConversationNotFoundException();
        }
        List<String> raws = redis.opsForList().range(turnKey(userId, sessionId), 0, -1);
        if (raws == null || raws.isEmpty()) {
            return List.of();
        }
        List<ConversationTurn> turns = new ArrayList<>(raws.size());
        for (String raw : raws) {
            ConversationTurn turn = decodeTurn(raw);
            if (turn != null) {
                turns.add(turn);
            }
        }
        return List.copyOf(turns);
    }

    @Override
    public void appendTurn(String userId, String sessionId, ConversationTurn turn) {
        // 持久化方向脱敏（J-08）：用户输入、助手文本与会话标题落库前过同一 Masker，
        // 手机号/身份证等 L1 以掩码形式持久化，L2 密钥类不落明文。
        turn = maskTurn(turn);
        long now = System.currentTimeMillis();
        String turnKey = turnKey(userId, sessionId);
        String metaKey = metaKey(userId);
        String idxKey = idxKey(userId);

        Long length = redis.opsForList().rightPush(turnKey, encodeTurn(turn));
        redis.opsForList().trim(turnKey, -properties.getMaxTurns(), -1);
        redis.expire(turnKey, retention);

        MetaJson existing = readMeta(metaKey, sessionId);
        String title = existing == null ? "" : existing.title();
        boolean titleLocked = existing != null && existing.titleLocked();
        long createdAt = existing == null ? now : existing.createdAt();
        if (!titleLocked && (title == null || title.isBlank())) {
            title = defaultTitle(turn.user());
        }
        int turnCount = (int) Math.min(length == null ? 1L : length, properties.getMaxTurns());
        MetaJson meta = new MetaJson(title, titleLocked, createdAt, now, turnCount, snippet(turn));
        redis.opsForHash().put(metaKey, sessionId, encodeMeta(meta));
        redis.expire(metaKey, retention);

        redis.opsForZSet().add(idxKey, sessionId, now);
        redis.expire(idxKey, retention);

        trimSessions(userId, idxKey, metaKey);
    }

    @Override
    public ConversationSummary rename(String userId, String sessionId, String title) {
        String normalized = ConversationTitles.normalize(masked(title));
        MetaJson meta = validMeta(userId, sessionId);
        if (meta == null) {
            throw new ConversationNotFoundException();
        }
        MetaJson next = new MetaJson(normalized, true, meta.createdAt(), meta.updatedAt(),
                meta.turnCount(), meta.lastSnippet());
        redis.opsForHash().put(metaKey(userId), sessionId, encodeMeta(next));
        redis.expire(metaKey(userId), retention);
        return toSummary(sessionId, next);
    }

    @Override
    public void delete(String userId, String sessionId) {
        redis.delete(turnKey(userId, sessionId));
        redis.opsForHash().delete(metaKey(userId), sessionId);
        redis.opsForZSet().remove(idxKey(userId), sessionId);
    }

    @Override
    public List<SessionMessage> recentMessages(String userId, String sessionId, int maxMessages) {
        int rounds = Math.max(1, (Math.max(1, maxMessages) + 1) / 2);
        List<String> raws = redis.opsForList().range(turnKey(userId, sessionId), -rounds, -1);
        if (raws == null || raws.isEmpty()) {
            return List.of();
        }
        List<SessionMessage> messages = new ArrayList<>();
        for (String raw : raws) {
            ConversationTurn turn = decodeTurn(raw);
            if (turn == null) {
                continue;
            }
            messages.add(SessionMessage.of("user", turn.user()));
            if (!turn.assistant().text().isBlank()) {
                messages.add(SessionMessage.of("assistant", turn.assistant().text()));
            }
        }
        return List.copyOf(messages);
    }

    @Override
    public Optional<String> recentSlots(String userId, String sessionId) {
        List<String> raws = redis.opsForList().range(turnKey(userId, sessionId), -1, -1);
        if (raws == null || raws.isEmpty()) {
            return Optional.empty();
        }
        ConversationTurn turn = decodeTurn(raws.get(0));
        if (turn == null || turn.slots() == null || turn.slots().isBlank()) {
            return Optional.empty();
        }
        return Optional.of(turn.slots());
    }

    @Override
    public String type() {
        return "redis-conversation";
    }

    private void trimSessions(String userId, String idxKey, String metaKey) {
        Long count = redis.opsForZSet().zCard(idxKey);
        if (count == null || count <= properties.getMaxSessions()) {
            return;
        }
        long overflow = count - properties.getMaxSessions();
        Set<String> oldest = redis.opsForZSet().range(idxKey, 0, overflow - 1);
        if (oldest == null) {
            return;
        }
        for (String sessionId : oldest) {
            redis.delete(turnKey(userId, sessionId));
            redis.opsForHash().delete(metaKey, sessionId);
            redis.opsForZSet().remove(idxKey, sessionId);
        }
    }

    private void evict(String userId, String metaKey, String idxKey, String sessionId) {
        redis.opsForHash().delete(metaKey, sessionId);
        redis.opsForZSet().remove(idxKey, sessionId);
        redis.delete(turnKey(userId, sessionId));
    }

    private MetaJson validMeta(String userId, String sessionId) {
        MetaJson meta = readMeta(metaKey(userId), sessionId);
        if (meta == null) {
            return null;
        }
        if (expired(meta.updatedAt(), System.currentTimeMillis())) {
            evict(userId, metaKey(userId), idxKey(userId), sessionId);
            return null;
        }
        return meta;
    }

    private MetaJson readMeta(String metaKey, String sessionId) {
        Object raw = redis.opsForHash().get(metaKey, sessionId);
        return raw == null ? null : decodeMeta(String.valueOf(raw));
    }

    private boolean expired(long updatedAt, long now) {
        return updatedAt + retention.toMillis() < now;
    }

    private ConversationSummary toSummary(String sessionId, MetaJson meta) {
        return new ConversationSummary(sessionId, meta.title(), meta.createdAt(),
                meta.updatedAt(), meta.turnCount(), meta.lastSnippet());
    }

    /** 持久化方向脱敏：与出网方向共用同一 Masker（L1 掩码、L2 密钥类替换）。 */
    private String masked(String raw) {
        return raw == null ? "" : masker.mask(raw).content();
    }

    private ConversationTurn maskTurn(ConversationTurn turn) {
        com.nxch.agent.core.conversation.AssistantSnapshot a = turn.assistant();
        List<com.nxch.agent.core.runtime.Evidence> evidence = a.evidence() == null ? List.of()
                : a.evidence().stream()
                .map(e -> new com.nxch.agent.core.runtime.Evidence(
                        e.source(), e.line(), e.ts(), masked(e.snippet()), e.masked()))
                .toList();
        List<com.nxch.agent.core.runtime.Action> actions = a.actions() == null ? List.of()
                : a.actions().stream()
                .map(x -> new com.nxch.agent.core.runtime.Action(
                        masked(x.description()), x.risk(), x.needsApproval()))
                .toList();
        com.nxch.agent.core.runtime.Clarification clarification = a.clarification() == null ? null
                : new com.nxch.agent.core.runtime.Clarification(
                        a.clarification().fields(), masked(a.clarification().prompt()));
        com.nxch.agent.core.conversation.AssistantSnapshot maskedAssistant =
                new com.nxch.agent.core.conversation.AssistantSnapshot(
                        masked(a.text()), a.status(), a.confidence(), a.steps(),
                        evidence, actions, clarification, a.degraded(), masked(a.degradeReason()));
        return new ConversationTurn(turn.ts(), masked(turn.user()), maskedAssistant, masked(turn.slots()));
    }

    private String snippet(ConversationTurn turn) {
        return truncate(turn.assistant().text(), properties.getSnippetLength());
    }

    private String defaultTitle(String userText) {
        String title = truncate(userText, TITLE_CODE_POINTS);
        return title.isBlank() ? "新会话" : title;
    }

    private static String truncate(String raw, int maxCodePoints) {
        String text = raw == null ? "" : raw.replaceAll("\\s+", " ").strip();
        if (text.isEmpty()) {
            return "";
        }
        int codePoints = text.codePointCount(0, text.length());
        if (codePoints <= maxCodePoints) {
            return text;
        }
        int end = text.offsetByCodePoints(0, maxCodePoints);
        return text.substring(0, end) + "…";
    }

    private String encodeTurn(ConversationTurn turn) {
        try {
            String json = MAPPER.writeValueAsString(turn);
            if (json.getBytes(StandardCharsets.UTF_8).length <= MAX_TURN_BYTES) {
                return json;
            }
            AssistantSnapshot assistant = turn.assistant();
            List<Evidence> stripped = assistant.evidence().stream()
                    .map(e -> new Evidence(e.source(), e.line(), e.ts(), "", e.masked()))
                    .toList();
            AssistantSnapshot compact = new AssistantSnapshot(assistant.text(), assistant.status(),
                    assistant.confidence(), assistant.steps(), stripped, assistant.actions(),
                    assistant.clarification(), assistant.degraded(), assistant.degradeReason());
            return MAPPER.writeValueAsString(
                    new ConversationTurn(turn.ts(), turn.user(), compact, turn.slots()));
        } catch (Exception e) {
            throw new IllegalStateException("对话历史序列化失败", e);
        }
    }

    private ConversationTurn decodeTurn(String raw) {
        try {
            return MAPPER.readValue(raw, ConversationTurn.class);
        } catch (Exception e) {
            log.warn("历史轮次解析失败，已跳过该条", e);
            return null;
        }
    }

    private String encodeMeta(MetaJson meta) {
        try {
            return MAPPER.writeValueAsString(meta);
        } catch (Exception e) {
            throw new IllegalStateException("会话摘要序列化失败", e);
        }
    }

    private MetaJson decodeMeta(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return MAPPER.readValue(raw, MetaJson.class);
        } catch (Exception e) {
            log.warn("会话摘要解析失败，已跳过该条", e);
            return null;
        }
    }

    static String idxKey(String userId) {
        return IDX_PREFIX + userId;
    }

    static String metaKey(String userId) {
        return META_PREFIX + userId;
    }

    static String turnKey(String userId, String sessionId) {
        return TURN_PREFIX + userId + ":" + sessionId;
    }

    /** 摘要 JSON：标题是否被用户改过、创建/活跃时间、轮次数与末条摘要。 */
    record MetaJson(String title, boolean titleLocked, long createdAt, long updatedAt,
                    int turnCount, String lastSnippet) {
    }
}

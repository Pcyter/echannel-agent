package com.nxch.agent.runtime.skill;

import com.nxch.agent.core.tool.AgentTool;
import com.nxch.agent.core.tool.Permission;
import com.nxch.agent.core.tool.ToolContext;
import com.nxch.agent.core.tool.ToolException;
import com.nxch.agent.core.tool.ToolNotAllowedException;
import com.nxch.agent.core.tool.ToolResult;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 任务 3.2：技能管理写工具（{@code user_skill_manage}，{@link Permission#WRITE}）。
 *
 * <p>动作：create/update/patch/write_file/remove_file/set_enabled/delete/fork。
 * 所有写目标硬解析到 {@code userDir(ctx.userId)}——入参中的 userId/path/scope 一律忽略，
 * 不存在任何写全局的动作（模型试图「改全局」时返回中文引导 fork，规格「对话内不得写全局技能目录」）。
 * 须本轮 {@code allowedTools} 显式含本工具才被 AuthorizingAgentTool 放行；fork 源为只读全局目录。</p>
 */
@Component
public class UserSkillManageTool implements AgentTool<UserSkillManageTool.Input, ToolResult> {

    private final UserSkillStore userStore;
    private final GlobalSkillStore globalStore;
    private final SkillPackageValidator validator;
    private final SkillAuditLogger audit;

    public UserSkillManageTool(UserSkillStore userStore, GlobalSkillStore globalStore,
                               SkillPackageValidator validator, SkillAuditLogger audit) {
        this.userStore = userStore;
        this.globalStore = globalStore;
        this.validator = validator;
        this.audit = audit;
    }

    /**
     * 写动作入参。{@code userId} 字段仅为兼容模型幻觉入参而保留，实现一律忽略并使用
     * {@link ToolContext#userId()}（规格：伪造入参 userId 不得造成跨用户写）。
     */
    public record Input(String action, String name, String content, String path, String fileContent,
                        Boolean enabled, Boolean overwrite, String userId) {
    }

    /** create/update 等动作的结果回执（含生效技能名与来源）。 */
    public record ManageResult(String action, String name, String message, List<String> resourcePaths) {
    }

    @Override
    public String name() {
        return "user_skill_manage";
    }

    @Override
    public String description() {
        return "管理我的个人技能（写操作）。create/update=按 SKILL.md 内容创建或更新；"
                + "patch=在正文追加段落；write_file/remove_file=写/删资源文件（仅 scripts/references/assets）；"
                + "set_enabled=启停；delete=删除；fork=把全局技能复制为个人副本。"
                + "全局技能不可修改——如需定制请用 fork 复制个人副本。";
    }

    @Override
    public Class<Input> inputType() {
        return Input.class;
    }

    @Override
    public Permission permission() {
        return Permission.WRITE;
    }

    @Override
    public ToolResult invoke(Input input, ToolContext ctx) throws ToolException {
        if (input == null || input.action() == null || input.action().isBlank()) {
            throw new ToolNotAllowedException(name(), "action 不能为空");
        }
        String userId = ctx.userId();
        String action = input.action().toLowerCase();
        // 显式拒绝任何「写全局」意图（模型可能自发造出 *_global 动作）
        if (action.endsWith("_global") || action.contains("global") && !action.equals("fork")) {
            throw new ToolNotAllowedException(name(), "全局技能由管理员维护，请 fork 个人副本");
        }
        try {
            ManageResult result = switch (action) {
                case "create", "update" -> createOrUpdate(userId, input, action);
                case "patch" -> patch(userId, input);
                case "write_file" -> writeFile(userId, input);
                case "remove_file" -> removeFile(userId, input);
                case "set_enabled" -> setEnabled(userId, input);
                case "delete" -> delete(userId, input);
                case "fork" -> fork(userId, input);
                default -> throw new ToolNotAllowedException(name(), "未知动作：" + input.action());
            };
            audit.record(userId, result.name(), mapSource(action), ctx.traceId(), "SUCCESS", null);
            return ToolResult.ok(result, result.message());
        } catch (RuntimeException e) {
            audit.record(userId, input.name(), mapSource(action), ctx.traceId(), "REJECTED", e.getMessage());
            throw e instanceof ToolException te ? te
                    : new ToolNotAllowedException(name(), safeMessage(e));
        }
    }

    // ---- 动作实现 ----

    private ManageResult createOrUpdate(String userId, Input input, String action) {
        if (input.content() == null || input.content().isBlank()) {
            throw new ToolNotAllowedException(name(), action + " 需要提供完整 SKILL.md 内容（content）");
        }
        SkillValidationResult r = validator.validateSingleMd("SKILL.md", input.content().getBytes(StandardCharsets.UTF_8));
        if (!r.isValid()) {
            throw new ToolNotAllowedException(name(), r.getErrorCode());
        }
        String name = r.getSkillName(); // 名称只取 frontmatter，与入参 name 无关
        if (input.name() != null && !input.name().isBlank()
                && !name.equals(input.name().trim())) {
            throw new ToolNotAllowedException(name(),
                    "frontmatter name 与入参 name 不一致：以 frontmatter 为准（" + name + "）");
        }
        ensureQuota(userId, name);
        userStore.saveAtomic(userId, name, r.getFiles());
        return new ManageResult(action, name, "技能已保存：" + name, new ArrayList<>(r.getFiles().keySet()));
    }

    private ManageResult patch(String userId, Input input) {
        SkillEntry existing = requireExisting(userId, input);
        if (input.content() == null || input.content().isBlank()) {
            throw new ToolNotAllowedException(name(), "patch 需要提供要追加的段落（content）");
        }
        // 取原始 SKILL.md（含 frontmatter），在 frontmatter 结束后追加段落，整体再过校验器
        Map<String, byte[]> current = userStore.readSkillFiles(userId, existing.name());
        String raw = new String(current.get("SKILL.md"), StandardCharsets.UTF_8);
        String patched = appendAfterFrontmatter(raw, input.content().trim());
        Map<String, byte[]> files = new LinkedHashMap<>(current);
        files.put("SKILL.md", patched.getBytes(StandardCharsets.UTF_8));
        SkillValidationResult r = validator.validateSkillFiles(files);
        if (!r.isValid()) {
            throw new ToolNotAllowedException(name(), r.getErrorCode());
        }
        userStore.saveAtomic(userId, existing.name(), files);
        return new ManageResult("patch", existing.name(), "技能已追加段落：" + existing.name(),
                new ArrayList<>(files.keySet()));
    }

    /** 在 frontmatter 第二个 {@code ---} 之后插入追加段落；无 frontmatter 时直接尾部追加。 */
    private String appendAfterFrontmatter(String raw, String appendix) {
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("(?s)\\A---\\n.*?\\n---\\n").matcher(raw);
        if (m.find()) {
            return raw.substring(0, m.end()) + "\n" + appendix + "\n" + raw.substring(m.end());
        }
        return raw + "\n\n" + appendix + "\n";
    }

    private ManageResult writeFile(String userId, Input input) {
        SkillEntry existing = requireExisting(userId, input);
        String path = input.path();
        String error = validator.checkResourcePath(path);
        if (error != null) {
            throw new ToolNotAllowedException(name(), error);
        }
        if ("SKILL.md".equals(path == null ? "" : path.replace('\\', '/'))) {
            throw new ToolNotAllowedException(name(), "SKILL.md 请用 create/update 动作，不要通过 write_file");
        }
        if (input.fileContent() == null || input.fileContent().length() > userStore.userSkillsMaxFileBytes()) {
            throw new ToolNotAllowedException(name(), "文件内容为空或超过单文件大小上限");
        }
        Map<String, byte[]> files = new LinkedHashMap<>(userStore.readSkillFiles(userId, existing.name()));
        files.put(path.replace('\\', '/'), input.fileContent().getBytes(StandardCharsets.UTF_8));
        userStore.saveAtomic(userId, existing.name(), files);
        return new ManageResult("write_file", existing.name(), "资源已写入：" + path, List.of(path));
    }

    private ManageResult removeFile(String userId, Input input) {
        SkillEntry existing = requireExisting(userId, input);
        String path = input.path() == null ? "" : input.path().replace('\\', '/');
        String error = validator.checkResourcePath(path);
        if (error != null || "SKILL.md".equals(path)) {
            throw new ToolNotAllowedException(name(), "路径非法或不可删除（SKILL.md 请用 delete）");
        }
        Map<String, byte[]> files = new LinkedHashMap<>(userStore.readSkillFiles(userId, existing.name()));
        if (files.remove(path) == null) {
            throw new ToolNotAllowedException(name(), "资源不存在：" + path);
        }
        userStore.saveAtomic(userId, existing.name(), files);
        return new ManageResult("remove_file", existing.name(), "资源已删除：" + path, List.of(path));
    }

    private ManageResult setEnabled(String userId, Input input) {
        requireRealName(input);
        if (input.enabled() == null) {
            throw new ToolNotAllowedException(name(), "set_enabled 需要提供 enabled（true/false）");
        }
        SkillEntry existing = userStore.load(userId, input.name().trim());
        if (existing == null) {
            throw new ToolNotAllowedException(name(), "技能不存在：" + input.name());
        }
        userStore.setEnabled(userId, existing.name(), input.enabled());
        return new ManageResult("set_enabled", existing.name(),
                "技能已" + (input.enabled() ? "启用" : "停用") + "：" + existing.name(), List.of());
    }

    private ManageResult delete(String userId, Input input) {
        requireRealName(input);
        SkillEntry existing = userStore.load(userId, input.name().trim());
        if (existing == null) {
            throw new ToolNotAllowedException(name(), "技能不存在：" + input.name());
        }
        userStore.delete(userId, existing.name());
        return new ManageResult("delete", existing.name(),
                "技能已删除（可在回收站恢复）：" + existing.name(), List.of());
    }

    /** fork：源=只读全局目录，目标=个人目录；整目录复制，全局零变化。 */
    private ManageResult fork(String userId, Input input) {
        requireRealName(input);
        String name = input.name().trim();
        SkillEntry global = globalStore.loadGlobal(name);
        if (global == null) {
            throw new ToolNotAllowedException(name(), "全局技能不存在：" + name);
        }
        Map<String, byte[]> files = globalStore.readSkillFiles(null, name);
        if (files.isEmpty() || !files.containsKey("SKILL.md")) {
            throw new ToolNotAllowedException(name(), "全局技能目录不完整，fork 已取消");
        }
        SkillValidationResult r = validator.validateSkillFiles(files);
        if (!r.isValid()) {
            throw new ToolNotAllowedException(name(), "全局技能未通过安全校验，fork 已取消：" + r.getErrorCode());
        }
        ensureQuota(userId, name);
        userStore.saveAtomic(userId, name, files);
        return new ManageResult("fork", name,
                "已 fork 全局技能为个人副本：" + name + "（后续修改只影响你的个人版）",
                new ArrayList<>(files.keySet()));
    }

    // ---- 公共小工具 ----

    private void ensureQuota(String userId, String name) {
        boolean exists = userStore.load(userId, name) != null;
        if (!exists && userStore.list(userId).size() >= userStore.userSkillsMaxSkillsPerUser()) {
            throw new ToolNotAllowedException(name(),
                    "技能数量已达上限（" + userStore.userSkillsMaxSkillsPerUser() + "），请先删除不用的技能");
        }
    }

    private SkillEntry requireExisting(String userId, Input input) {
        requireRealName(input);
        SkillEntry existing = userStore.load(userId, input.name().trim());
        if (existing == null) {
            throw new ToolNotAllowedException(name(), "技能不存在，请先用 create 创建：" + input.name());
        }
        return existing;
    }

    private void requireRealName(Input input) {
        if (input.name() == null || input.name().isBlank()) {
            throw new ToolNotAllowedException(name(), "需要提供 name");
        }
    }

    private String mapSource(String action) {
        return "fork".equals(action) ? "CHAT_FORK" : "CHAT_" + action.toUpperCase();
    }

    private String safeMessage(RuntimeException e) {
        String msg = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
        return msg.length() > 300 ? msg.substring(0, 300) : msg;
    }
}

package com.nxch.agent.runtime.skill;

import com.nxch.agent.core.tool.AgentTool;
import com.nxch.agent.core.tool.Permission;
import com.nxch.agent.core.tool.ToolContext;
import com.nxch.agent.core.tool.ToolException;
import com.nxch.agent.core.tool.ToolNotAllowedException;
import com.nxch.agent.core.tool.ToolResult;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 任务 3.2：技能只读查询工具（{@code user_skill_query}，{@link Permission#READ_ONLY}）。
 *
 * <p>动作：{@code list}（个人+全局+生效视图）、{@code get}（按 source 查详情）、
 * {@code list_global}（仅全局）。只读默认放行（HarnessPermissionPolicy.READ_ONLY_TOOLS）；
 * 输出为无绝对路径的 Map（来源 PERSONAL/GLOBAL/EFFECTIVE，同名个人覆盖全局）。</p>
 */
@Component
public class UserSkillQueryTool implements AgentTool<UserSkillQueryTool.Input, ToolResult> {

    private final UserSkillStore userStore;
    private final GlobalSkillStore globalStore;

    public UserSkillQueryTool(UserSkillStore userStore, GlobalSkillStore globalStore) {
        this.userStore = userStore;
        this.globalStore = globalStore;
    }

    /** 动作入参：list/get/list_global；get 时 name 必填，source 可选 personal/global/effective。 */
    public record Input(String action, String name, String source) {
    }

    @Override
    public String name() {
        return "user_skill_query";
    }

    @Override
    public String description() {
        return "查询已安装技能（只读）。list=列出我的个人技能与全局技能及实际生效版；"
                + "get=查看技能详情（含正文）；list_global=仅列全局技能。"
                + "不要用它修改技能，也不要用于读取工作区文件。";
    }

    @Override
    public Class<Input> inputType() {
        return Input.class;
    }

    @Override
    public Permission permission() {
        return Permission.READ_ONLY;
    }

    @Override
    public ToolResult invoke(Input input, ToolContext ctx) throws ToolException {
        if (input == null || input.action() == null || input.action().isBlank()) {
            throw new ToolNotAllowedException(name(), "action 不能为空（list/get/list_global）");
        }
        String userId = ctx.userId();
        switch (input.action()) {
            case "list" -> {
                return ToolResult.ok(effectiveView(userId), "已返回技能列表（个人/全局/生效版）");
            }
            case "list_global" -> {
                List<Map<String, Object>> items = new ArrayList<>();
                for (SkillEntry e : globalStore.listGlobal()) {
                    if (e.enabled()) {
                        items.add(summaryOf(e, sourceOf(e.name(), userId)));
                    }
                }
                return ToolResult.ok(Map.of("skills", items), "已返回全局技能列表");
            }
            case "get" -> {
                if (input.name() == null || input.name().isBlank()) {
                    throw new ToolNotAllowedException(name(), "get 动作需要提供 name");
                }
                SkillEntry entry = resolve(userId, input.name(), input.source());
                if (entry == null) {
                    throw new ToolNotAllowedException(name(), "技能不存在：" + input.name());
                }
                // 正文超 maxResultBytes（8KB）时硬截断，避免大技能正文撑爆本轮上下文
                String content = entry.content();
                boolean truncated = content.length() > maxResultBytes();
                Map<String, Object> data = detailOf(
                        truncated ? new SkillEntry(entry.name(), entry.description(), entry.version(),
                                content.substring(0, maxResultBytes()), entry.resources(), entry.resourcePaths(),
                                entry.enabled(), entry.updatedAtMillis(), entry.originDir())
                                : entry,
                        sourceOf(entry.name(), userId));
                return truncated ? ToolResult.truncated(data, "技能正文过长，已截断显示前部分（可用 read_file 读原文）")
                        : ToolResult.ok(data, "已返回技能详情");
            }
            default -> throw new ToolNotAllowedException(name(),
                    "未知动作：" + input.action() + "（支持 list/get/list_global）");
        }
    }

    /** 生效视图：全局 ∪ 个人，同名标记 EFFECTIVE 并以个人版内容为准。 */
    private Map<String, Object> effectiveView(String userId) {
        Map<String, SkillEntry> merged = new LinkedHashMap<>();
        for (SkillEntry e : globalStore.listGlobal()) {
            if (e.enabled()) {
                merged.put(e.name(), e); // 停用全局不参与生效视图
            }
        }
        for (SkillEntry e : userStore.list(userId)) {
            merged.put(e.name(), e); // 个人覆盖全局
        }
        List<Map<String, Object>> items = new ArrayList<>();
        for (SkillEntry e : merged.values()) {
            items.add(summaryOf(e, sourceOf(e.name(), userId)));
        }
        return Map.of("skills", items);
    }

    private SkillEntry resolve(String userId, String name, String source) {
        SkillEntry personal = userStore.load(userId, name);
        SkillEntry global = globalStore.loadGlobal(name);
        String src = source == null ? "effective" : source.toLowerCase();
        return switch (src) {
            case "personal" -> personal;
            case "global" -> global;
            default -> personal != null ? personal : global;
        };
    }

    private SkillModels.Source sourceOf(String name, String userId) {
        boolean p = userStore.load(userId, name) != null;
        boolean g = globalStore.loadGlobal(name) != null;
        if (p && g) {
            return SkillModels.Source.EFFECTIVE;
        }
        return p ? SkillModels.Source.PERSONAL : SkillModels.Source.GLOBAL;
    }

    private Map<String, Object> summaryOf(SkillEntry e, SkillModels.Source source) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("name", e.name());
        m.put("description", e.description());
        m.put("version", e.version());
        m.put("enabled", e.enabled());
        m.put("updatedAt", e.updatedAtMillis());
        m.put("resourcePaths", e.resourcePaths());
        m.put("source", source.name());
        return m;
    }

    private Map<String, Object> detailOf(SkillEntry e, SkillModels.Source source) {
        Map<String, Object> m = summaryOf(e, source);
        m.put("content", e.content());
        return m;
    }
}

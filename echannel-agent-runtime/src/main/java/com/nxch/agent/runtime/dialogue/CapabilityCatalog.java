package com.nxch.agent.runtime.dialogue;

import com.nxch.agent.core.tool.AgentTool;
import com.nxch.agent.core.tool.Permission;
import com.nxch.agent.core.tool.ToolRegistry;

import java.util.ArrayList;
import java.util.List;

/**
 * 能力清单（7.1）：从 {@link ToolRegistry} 生成面向用户的中文能力描述，
 * 供系统提示使用——提示词里不再出现内部工具名，避免模型把工具名复述给用户。
 *
 * <p>能力名与权限标记来自 {@link UserFacingText} 的动作映射与工具自身的
 * {@link AgentTool#permission()}；未登记的工具跳过（运维工具不进入对话能力清单）。</p>
 */
public final class CapabilityCatalog {

    private CapabilityCatalog() {
    }

    /**
     * 生成中文能力清单：每行「能力名（需授权）」或「能力名」。
     * 只登记需求域四件（查询/新建/审批/驳回），其余工具不进入对话提示。
     */
    public static List<String> capabilities(ToolRegistry registry) {
        List<String> out = new ArrayList<>();
        for (String tool : List.of(
                "rdmp_requirement_query",
                "rdmp_requirement_create",
                "rdmp_requirement_approve",
                "rdmp_requirement_reject",
                "user_skill_query",
                "user_skill_manage")) {
            AgentTool<?, ?> found = registry.find(tool).orElse(null);
            if (found == null) {
                continue;
            }
            String label = UserFacingText.actionName(tool);
            boolean write = found.permission() == Permission.WRITE;
            if ("本次操作".equals(label)) {
                continue;
            }
            if (write && "rdmp_requirement_reject".equals(tool)) {
                out.add(label + "（独立授权，必须填写驳回原因）");
            } else if (write) {
                out.add(label + "（需单独授权）");
            } else {
                out.add(label);
            }
        }
        return out;
    }

    /**
     * 面向系统提示的工具摘要：中文能力清单，不含任何内部工具名。
     */
    public static String toolHint(ToolRegistry registry) {
        List<String> caps = capabilities(registry);
        if (caps.isEmpty()) {
            return "当前没有可用的业务工具。";
        }
        StringBuilder sb = new StringBuilder("可用能力：");
        for (int i = 0; i < caps.size(); i++) {
            if (i > 0) {
                sb.append('、');
            }
            sb.append(caps.get(i));
        }
        sb.append("。");
        return sb.toString();
    }
}

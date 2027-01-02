package com.nxch.agent.runtime.dialogue;

import io.agentscope.core.permission.PermissionBehavior;
import io.agentscope.core.permission.PermissionContextState;
import io.agentscope.core.permission.PermissionMode;
import io.agentscope.core.permission.PermissionRule;

import java.util.Collection;
import java.util.List;

/**
 * Harness 权限策略：默认 {@link PermissionMode#DONT_ASK}（未显式放行即拒绝），
 * 既不让 Harness 自动注入的工作区工具、Plan Mode、子 Agent 与沙箱被一并关掉，
 * 也不让它们绕过本轮写授权。
 *
 * <p>{@code DONT_ASK} 下 {@code ToolBase.checkPermissions} 默认返回 PASSTHROUGH 会落到 DENY，
 * 因此必须为允许使用的只读/沙箱内置工具逐项登记 {@link PermissionBehavior#ALLOW}；
 * 宿主侧无沙箱时的 {@code execute}/{@code write_file}/{@code edit_file} 则登记 DENY。</p>
 */
public final class HarnessPermissionPolicy {

    public static final List<String> WRITE_TOOLS = List.of(
            "rdmp_requirement_create", "rdmp_requirement_approve", "rdmp_requirement_reject",
            // 任务 3.4：技能管理写工具（create/update/patch/write_file/remove_file/set_enabled/delete/fork），
            // 须本轮 allowedTools 显式含该工具才放行；写目标在工具实现内硬限定个人目录
            "user_skill_manage");
    /**
     * 宿主执行路径与高危内置工具：任何场景都不放行。
     * 注意 {@code plan_exit} 不在此列：它是框架 Plan Mode 内置的“退出计划/请求批准”闸门，
     * {@code PlanExitTool.checkPermissions} 固定返回 {@code ask}（人工批准），本身不执行任何写入；
     * 计划退出后的真实写操作仍由下方 WRITE_TOOLS 按本轮 allowedTools 判定，不会因退出计划而放权。
     */
    public static final List<String> ALWAYS_DENY_TOOLS = List.of(
            "agent_generate", "deliver_artifact", "web_search", "web_fetch",
            "memory_save", "team", "task_cancel");
    public static final String HOST_EXECUTE_TOOL = "execute";
    /** 仅沙箱内可用（容器隔离、无 deliver_artifact），宿主模式下拒绝。 */
    public static final List<String> SANDBOX_TOOLS = List.of("execute", "write_file", "edit_file");

    /**
     * 显式放行的只读工作区/计划/子 Agent/沙箱基础工具。
     *
     * <p>{@code plan_exit} 也在此列：它只把 Plan Mode 状态切回 BUILD（框架实现不写任何业务数据），
     * 不能因为 {@code PlanExitTool.checkPermissions} 返回 ASK 而在 {@code DONT_ASK} 下被默认拒绝，
     * 否则计划永远无法退出。退出后的业务写操作仍由 {@link #WRITE_TOOLS} 与
     * {@link AuthorizingAgentTool} 按本轮 {@code allowedTools} 双重判定，不会隐式放权。</p>
     */
    public static final List<String> READ_ONLY_TOOLS = List.of(
            "read_file", "list_files", "grep_files", "glob_files",
            "session_history", "session_list", "session_search",
            "memory_get", "memory_search",
            "task_list", "task_output", "wait_async_results",
            "agent_list", "agent_send", "agent_spawn",
            "plan_enter", "plan_write", "plan_exit",
            "rdmp_requirement_query",
            // 任务 3.4：技能只读查询（list/get/list_global）默认放行，无授权要求
            "user_skill_query");

    private static final String SOURCE = "nxch-policy";

    private HarnessPermissionPolicy() {
    }

    /** 宿主模式（无沙箱）权限策略，兼容既有单测。 */
    public static PermissionContextState forAllowedTools(Collection<String> allowedTools) {
        return forAllowedTools(allowedTools, false);
    }

    /** 按本轮 allowedTools 与沙箱开关构造权限上下文。 */
    public static PermissionContextState forAllowedTools(Collection<String> allowedTools, boolean sandboxEnabled) {
        Collection<String> allowed = allowedTools == null ? List.of() : allowedTools;
        PermissionContextState.Builder builder = PermissionContextState.builder()
                .mode(PermissionMode.DONT_ASK);
        for (String tool : READ_ONLY_TOOLS) {
            builder.addAllowRule(tool, rule(tool, PermissionBehavior.ALLOW));
        }
        for (String tool : ALWAYS_DENY_TOOLS) {
            builder.addDenyRule(tool, rule(tool, PermissionBehavior.DENY));
        }
        for (String tool : SANDBOX_TOOLS) {
            if (sandboxEnabled) {
                builder.addAllowRule(tool, rule(tool, PermissionBehavior.ALLOW));
            } else {
                builder.addDenyRule(tool, rule(tool, PermissionBehavior.DENY));
            }
        }
        for (String tool : WRITE_TOOLS) {
            if (allowed.contains(tool)) {
                builder.addAllowRule(tool, rule(tool, PermissionBehavior.ALLOW));
            } else {
                builder.addDenyRule(tool, rule(tool, PermissionBehavior.DENY));
            }
        }
        return builder.build();
    }

    private static PermissionRule rule(String toolName, PermissionBehavior behavior) {
        return new PermissionRule(toolName, null, behavior, SOURCE);
    }
}

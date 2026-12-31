package com.nxch.agent.runtime.dialogue;

import com.nxch.agent.core.model.ModelGateway;
import com.nxch.agent.core.model.ModelResponse;
import com.nxch.agent.core.session.InMemorySessionStore;
import com.nxch.agent.core.session.SessionStore;
import com.nxch.agent.runtime.config.AgentProperties;
import com.nxch.agent.runtime.session.SessionBackedAgentStateStore;
import io.agentscope.core.permission.PermissionBehavior;
import io.agentscope.core.permission.PermissionContextState;
import io.agentscope.core.permission.PermissionRule;
import io.agentscope.core.state.AgentStateStore;
import io.agentscope.harness.agent.HarnessAgent;
import io.agentscope.harness.agent.subagent.SubagentDeclaration;
import io.agentscope.harness.agent.subagent.WorkspaceMode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collection;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 任务 4.1/4.2/4.3 的装配级验收：
 * 工作区种子物化与配置审计、计划模式状态机与退出不放松写授权、
 * requirement-reviewer 只读声明与权限继承。
 *
 * <p>这里不跑完整 ReAct 循环，而是直接构建 {@link HarnessAgent} 并断言其工具面、
 * 权限上下文、计划状态机与子 Agent 声明，避免依赖真实模型；“模型调用经守门网关”
 * 由 {@link HarnessCompactionIntegrationTest} 经脚本 {@link ModelGateway} 覆盖。</p>
 */
class HarnessWorkspaceAssemblyTest {

    private final SessionStore sessionStore = new InMemorySessionStore(120);
    private final AgentStateStore stateStore = new SessionBackedAgentStateStore(sessionStore);

    /** 不触发任何模型调用的占位网关；装配阶段不应调用它。 */
    private static ModelGateway unusedGateway() {
        return (messages, options) -> ModelResponse.ok("{}", 0, 0, "stub");
    }

    private AgentProperties propsWithWorkspace(Path workspace) {
        AgentProperties base = AgentProperties.testDefaults();
        AgentProperties.Harness h = base.harness();
        return new AgentProperties(base.env(), base.guard(), base.model(), base.session(),
                base.dialogue(), base.decomposition(),
                new AgentProperties.Harness(h.mode(), workspace.toString(), h.planModeEnabled(),
                        h.taskListEnabled(), h.compactionTriggerMessages(), h.compactionKeepMessages(),
                        h.toolResultEvictionChars(), h.sandboxImage(), h.sandboxIsolationScope(),
                        h.sandboxTimeoutSeconds(), h.stateKeyPrefix(), h.snapshotKeyPrefix(),
                        h.executionGuardKeyPrefix(), false, h.memoryHooksEnabled(), h.distributedEnabled()));
    }

    private HarnessAgent build(AgentProperties props, Collection<String> allowedTools,
                               String userId, String sessionId) {
        HarnessWorkspaceSeed seed = new HarnessWorkspaceSeed(props);
        HarnessAgentFactory factory = new HarnessAgentFactory(props, stateStore, seed);
        AgentScopeModelAdapter adapter = new AgentScopeModelAdapter(unusedGateway(), "mock", 4096);
        return factory.create(adapter, new io.agentscope.core.tool.Toolkit(), "测试人格",
                allowedTools, 4, userId, sessionId);
    }

    // ---------------- 4.1 工作区种子与配置审计 ----------------

    @Test
    void workspaceSeedsAreMaterializedAndUserFilesAreNotOverwritten(@TempDir Path temp) throws Exception {
        Path root = temp.resolve("ws");
        AgentProperties props = propsWithWorkspace(root);
        HarnessWorkspaceSeed seed = new HarnessWorkspaceSeed(props);
        seed.initialize();

        Path userAgents = root.resolve("AGENTS.md");
        assertThat(Files.exists(userAgents)).isTrue();
        assertThat(Files.exists(root.resolve("tools.json"))).isTrue();
        assertThat(Files.exists(root.resolve("knowledge/README.md"))).isTrue();
        assertThat(Files.exists(root.resolve("subagents/requirement-reviewer.md"))).isTrue();

        // 用户改过的 AGENTS.md 不被覆盖；tools.json 作为受审计策略每次刷新
        Files.writeString(userAgents, "# 我的定制人格");
        seed.initialize();
        assertThat(Files.readString(userAgents)).isEqualTo("# 我的定制人格");
        assertThat(Files.readString(root.resolve("tools.json"))).contains("\"deny\"");

        var toolsConfig = seed.toolsConfig();
        assertThat(toolsConfig.isDefaultToolsEnabled()).isTrue();
        // 不设 allow 白名单，避免过滤掉 Harness 自动注入的内置能力
        assertThat(toolsConfig.getAllow()).isNullOrEmpty();
        assertThat(toolsConfig.getDeny()).contains("memory_save", "task_cancel");
    }

    @Test
    void workspaceIsIsolatedPerUserAndSession(@TempDir Path temp) {
        AgentProperties props = propsWithWorkspace(temp.resolve("ws"));
        HarnessWorkspaceSeed seed = new HarnessWorkspaceSeed(props);

        Path aS1 = HarnessAgentFactory.resolveWorkspace(props.harness().workspace(), "uA", "s1");
        Path bS1 = HarnessAgentFactory.resolveWorkspace(props.harness().workspace(), "uB", "s1");
        Path aS2 = HarnessAgentFactory.resolveWorkspace(props.harness().workspace(), "uA", "s2");
        seed.materialize(aS1);
        seed.materialize(bS1);

        assertThat(aS1).isNotEqualTo(bS1);
        assertThat(aS1).isNotEqualTo(aS2);
        assertThat(Files.exists(aS1.resolve("AGENTS.md"))).isTrue();
        assertThat(Files.exists(bS1.resolve("AGENTS.md"))).isTrue();
        // 路径穿越身份段被编码，不能逃出工作区根
        Path tricky = HarnessAgentFactory.resolveWorkspace(props.harness().workspace(), "../../etc", "s1");
        assertThat(tricky.startsWith(temp.resolve("ws").toAbsolutePath().normalize())).isTrue();
        assertThat(tricky.toString()).doesNotContain("..");
    }

    // ---------------- 4.2 Plan Mode 状态机与退出不放权 ----------------

    @Test
    void planModeLifecyclePersistsAcrossAgentRebuildAndExitDoesNotGrantWritePermission(@TempDir Path temp) {
        AgentProperties props = propsWithWorkspace(temp.resolve("ws"));
        HarnessAgent agent = build(props, Set.of(), "u1", "s1");
        try {
            assertThat(agent.isPlanModeActive("u1", "s1")).isFalse();
            agent.enterPlanMode("u1", "s1");
            assertThat(agent.isPlanModeActive("u1", "s1"))
                    .as("进入计划模式后状态应可从 AgentState 恢复").isTrue();
            String planFile = agent.getDelegate().getAgentState("u1", "s1")
                    .getPlanModeContext().getCurrentPlanFile();
            assertThat(planFile).isEqualTo("plans/PLAN.md");
        } finally {
            agent.close();
        }

        // 模拟下一轮重建 agent：计划阶段与计划文件路径从 SessionBackedAgentStateStore 恢复
        HarnessAgent restored = build(props, Set.of(), "u1", "s1");
        try {
            assertThat(restored.isPlanModeActive("u1", "s1")).isTrue();
            assertThat(restored.getDelegate().getAgentState("u1", "s1")
                    .getPlanModeContext().getCurrentPlanFile()).isEqualTo("plans/PLAN.md");

            // 退出计划模式：只切换 Plan Mode 状态，不改变权限上下文
            restored.exitPlanMode("u1", "s1");
            assertThat(restored.isPlanModeActive("u1", "s1")).isFalse();

            PermissionContextState permissions = restored.getDelegate().getPermissionContext();
            assertThat(permissions.getMode())
                    .isEqualTo(io.agentscope.core.permission.PermissionMode.DONT_ASK);
            // 未授权写工具仍然 DENY：退出计划不等于放权
            assertThat(isDenied(permissions, "rdmp_requirement_create")).isTrue();
            assertThat(isDenied(permissions, "rdmp_requirement_approve")).isTrue();
            // plan_exit 本身可用（退出闸门），但它不是业务写工具
            assertThat(permissions.getAllowRules().get("plan_exit")).isNotNull();
        } finally {
            restored.close();
        }
    }

    @Test
    void planToolsAndTaskListAreRegisteredAndShellDisabled(@TempDir Path temp) {
        AgentProperties props = propsWithWorkspace(temp.resolve("ws"));
        HarnessAgent agent = build(props, Set.of(), "u1", "s1");
        try {
            Set<String> names = agent.getDelegate().getToolkit().getToolNames();
            assertThat(names).contains("plan_enter", "plan_write", "plan_exit");
            assertThat(names).contains("task_list", "todo_write");
            // agent_generate 必须被禁用
            assertThat(names).doesNotContain("agent_generate");
            // 不配置交付目标：不注册 deliver_artifact
            assertThat(names).doesNotContain("deliver_artifact");

            PermissionContextState permissions = agent.getDelegate().getPermissionContext();
            // 计划白名单工具显式 ALLOW；宿主 shell/文件工具在无沙箱时已注册但 DENY
            assertThat(permissions.getAllowRules().get("plan_write")).isNotNull();
            assertThat(isDenied(permissions, "execute")).isTrue();
            assertThat(isDenied(permissions, "write_file")).isTrue();
            assertThat(isDenied(permissions, "edit_file")).isTrue();
        } finally {
            agent.close();
        }
    }

    // ---------------- 4.3 requirement-reviewer 只读子 Agent ----------------

    @Test
    void reviewerDeclarationIsReadOnlyIsolatedAndPermissionInheriting() {
        // 通过反射不可取私有声明，改为构建 agent 后从子 Agent 管理器/工具面验证；
        // 同时直接校验工厂产出的声明契约（包内可见测试通过公开 builder 等价构造校验常量）。
        HarnessAgentFactory factory = new HarnessAgentFactory(
                AgentProperties.testDefaults(), stateStore,
                new HarnessWorkspaceSeed(AgentProperties.testDefaults()));
        SubagentDeclaration declaration = factory.reviewerDeclaration();

        assertThat(declaration.getName()).isEqualTo("requirement-reviewer");
        assertThat(declaration.getWorkspaceMode()).isEqualTo(WorkspaceMode.ISOLATED);
        assertThat(declaration.getSteps()).isEqualTo(3);
        assertThat(declaration.getMaxIters()).isEqualTo(3);
        assertThat(declaration.isInheritParentPermissions()).isTrue();
        assertThat(declaration.isHidden()).isTrue();
        assertThat(declaration.getExposeToUser()).isFalse();
        assertThat(declaration.getTools()).containsExactly(
                "read_file", "list_files", "grep_files", "glob_files", "rdmp_requirement_query");
        assertThat(declaration.getTools())
                .as("子 Agent 工具白名单不得包含任何写/执行/交付工具")
                .doesNotContain("rdmp_requirement_create", "rdmp_requirement_approve",
                        "rdmp_requirement_reject", "execute", "write_file", "edit_file",
                        "deliver_artifact", "agent_spawn");
    }

    @Test
    void builtInGeneralPurposeIsNotDisabled(@TempDir Path temp) {
        AgentProperties props = propsWithWorkspace(temp.resolve("ws"));
        HarnessAgent agent = build(props, Set.of(), "u1", "s1");
        try {
            // 禁用的是动态生成 agent（disableDynamicSubagents），内置 general-purpose 委派能力保留：
            // agent_spawn 作为子 Agent 委派入口在权限与工具面中存在
            Set<String> names = agent.getDelegate().getToolkit().getToolNames();
            assertThat(names).contains("agent_spawn", "agent_list", "agent_send");
        } finally {
            agent.close();
        }
    }

    private static boolean isDenied(PermissionContextState state, String tool) {
        List<PermissionRule> rules = state.getDenyRules().get(tool);
        return rules != null && rules.stream()
                .anyMatch(rule -> rule.behavior() == PermissionBehavior.DENY);
    }
}

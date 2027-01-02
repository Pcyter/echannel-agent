package com.nxch.agent.runtime.dialogue;

import com.nxch.agent.runtime.config.AgentProperties;
import com.nxch.agent.runtime.skill.GlobalSkillStore;
import com.nxch.agent.runtime.skill.EnabledSkillsRepository;
import com.nxch.agent.runtime.skill.SkillPathNormalizer;
import com.nxch.agent.runtime.skill.UserSkillStore;
import io.agentscope.core.skill.repository.FileSystemSkillRepository;
import io.agentscope.core.state.AgentStateStore;
import io.agentscope.core.tool.Toolkit;
import io.agentscope.harness.agent.DistributedStore;
import io.agentscope.harness.agent.HarnessAgent;
import io.agentscope.harness.agent.IsolationScope;
import io.agentscope.harness.agent.memory.MemoryConfig;
import io.agentscope.harness.agent.memory.compaction.CompactionConfig;
import io.agentscope.harness.agent.memory.compaction.ToolResultEvictionConfig;
import io.agentscope.harness.agent.filesystem.spec.SandboxFilesystemSpec;
import io.agentscope.harness.agent.sandbox.impl.docker.DockerFilesystemSpec;
import io.agentscope.harness.agent.sandbox.snapshot.SandboxSnapshotSpec;
import io.agentscope.harness.agent.subagent.SubagentDeclaration;
import io.agentscope.harness.agent.subagent.WorkspaceMode;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.nio.file.Path;
import java.util.Collection;
import java.util.List;

/**
 * HarnessAgent 统一装配点：工作区、Plan Mode、子 Agent、沙箱、压缩与权限策略在此集中配置，
 * 全部自动注入能力保持开启，但都受 {@link HarnessPermissionPolicy} 与业务授权闸门约束。
 */
@Component
public class HarnessAgentFactory {

    public static final String AGENT_ID = "echannel-dialogue";
    private static final String PLAN_DIR = "plans";
    /** 缺省身份（RuntimeContext 也有同样的匿名兜底），避免 null 拼出 "null" 目录。 */
    private static final String ANONYMOUS = "anonymous";

    private static final List<String> REVIEWER_READ_ONLY_TOOLS = List.of(
            "read_file", "list_files", "grep_files", "glob_files", "rdmp_requirement_query");

    private final AgentProperties properties;
    private final AgentStateStore stateStore;
    private final HarnessWorkspaceSeed workspaceSeed;
    private final DistributedStore distributedStore;
    private final SandboxSnapshotSpec snapshotSpec;
    private final UserSkillStore userSkillStore;
    private final GlobalSkillStore globalSkillStore;

    @Autowired
    public HarnessAgentFactory(AgentProperties properties, AgentStateStore stateStore,
                               HarnessWorkspaceSeed workspaceSeed,
                               @Autowired(required = false) DistributedStore distributedStore,
                               @Autowired(required = false) SandboxSnapshotSpec snapshotSpec,
                               @Autowired(required = false) UserSkillStore userSkillStore,
                               @Autowired(required = false) GlobalSkillStore globalSkillStore) {
        this.properties = properties;
        this.stateStore = stateStore;
        this.workspaceSeed = workspaceSeed;
        this.distributedStore = distributedStore;
        this.snapshotSpec = snapshotSpec;
        this.userSkillStore = userSkillStore;
        this.globalSkillStore = globalSkillStore;
    }

    public HarnessAgentFactory(AgentProperties properties, AgentStateStore stateStore,
                               HarnessWorkspaceSeed workspaceSeed,
                               DistributedStore distributedStore) {
        this(properties, stateStore, workspaceSeed, distributedStore, null, null, null);
    }

    public HarnessAgentFactory(AgentProperties properties, AgentStateStore stateStore,
                               HarnessWorkspaceSeed workspaceSeed) {
        this(properties, stateStore, workspaceSeed, null, null, null, null);
    }

    public HarnessAgent create(AgentScopeModelAdapter adapter, Toolkit toolkit, String sysPrompt,
                               Collection<String> allowedTools, int maxIters) {
        return create(adapter, toolkit, sysPrompt, allowedTools, maxIters, null, null);
    }

    /**
     * @param userId    当前请求用户，用于工作区/计划文件按用户隔离
     * @param sessionId 当前会话，用于工作区/计划文件按会话隔离
     */
    public HarnessAgent create(AgentScopeModelAdapter adapter, Toolkit toolkit, String sysPrompt,
                               Collection<String> allowedTools, int maxIters,
                               String userId, String sessionId) {
        AgentProperties.Harness h = properties.harness();
        if (h.isSandboxEnabled() && !DockerSandboxProbe.available()) {
            throw new SandboxUnavailableException("Docker 沙箱后端不可达，已停止本轮执行且不回退宿主 shell");
        }
        Path workspace = resolveWorkspace(h.workspace(), userId, sessionId);
        workspaceSeed.materialize(workspace);
        HarnessAgent.Builder builder = HarnessAgent.builder()
                .agentId(AGENT_ID)
                .name(AGENT_ID)
                .description(com.nxch.agent.core.runtime.DialoguePersona.POSITIONING)
                .sysPrompt(sysPrompt)
                .model(adapter)
                .toolkit(toolkit)
                .maxIters(maxIters)
                .workspace(workspace)
                .planFileDirectory(PLAN_DIR)
                .toolsConfig(workspaceSeed.toolsConfig())
                .permissionContext(HarnessPermissionPolicy.forAllowedTools(allowedTools, h.isSandboxEnabled()))
                .compaction(CompactionConfig.builder()
                        .model(adapter)
                        .triggerMessages(h.compactionTriggerMessages())
                        .keepMessages(h.compactionKeepMessages())
                        .build())
                .toolResultEviction(ToolResultEvictionConfig.builder()
                        .maxResultChars(h.toolResultEvictionChars())
                        .build())
                .enableMetaTool(false)
                .enablePlanMode(h.isPlanModeEnabled())
                .enableTaskList(h.isTaskListEnabled())
                .allowShellInPlanMode(false)
                .disableWebTools()
                .disableDynamicSubagents()
                .subagent(reviewerDeclaration())
                .enableAgentTracingLog(false);
        if (h.isMemoryHooksEnabled()) {
            builder.memory(MemoryConfig.defaults());
        } else {
            builder.disableMemoryHooks();
        }
        if (h.isSandboxEnabled()) {
            SandboxFilesystemSpec filesystem = new DockerFilesystemSpec()
                    .image(h.sandboxImage())
                    .isolationScope(IsolationScope.valueOf(h.sandboxIsolationScope()))
                    .workspaceProjectionEnabled(true)
                    .workspaceProjectionRoots(List.of("AGENTS.md", "knowledge", "subagents", "tools.json"));
            if (h.isDistributedEnabled() && snapshotSpec != null) {
                filesystem.snapshotSpec(snapshotSpec);
            }
            builder.filesystem(filesystem);
        }
        if (properties.harness().isDistributedEnabled() && distributedStore != null) {
            builder.distributedStore(distributedStore);
        } else {
            builder.stateStore(stateStore);
        }
        // 任务 3.1：双技能仓库按「先全局后个人」注册——框架 mergeRepositories 以 LinkedHashMap.put
        // 按注册顺序合并，后注册者覆盖同名技能，故同名时个人版生效（design D2）。
        // 全局仓库只读（setWriteable(false)），写句柄仅 admin 接口的 GlobalSkillStore；
        // 仓库实例每轮新建、禁止缓存到共享字段，避免跨用户读到上一轮技能目录。
        AgentProperties.UserSkills us = properties.userSkills();
        if (us.isGlobalEnabled() && globalSkillStore != null) {
            Path globalDir = globalSkillStore.globalDir();
            if (java.nio.file.Files.isDirectory(globalDir)) {
                EnabledSkillsRepository globalRepo = new EnabledSkillsRepository(globalDir);
                globalRepo.setWriteable(false);
                builder.skillRepository(globalRepo);
            }
        }
        if (us.isEnabled() && userSkillStore != null
                && userId != null && !userId.isBlank()
                && !SkillPathNormalizer.isAnonymous(userId)) {
            Path userDir = userSkillStore.userDir(userId);
            if (java.nio.file.Files.isDirectory(userDir)) {
                builder.skillRepository(new EnabledSkillsRepository(userDir));
            }
        }
        return builder.build();
    }

    /**
     * 本地工作区按 {@code <root>/<userId>/<sessionId>} 隔离。框架的默认计划文件是固定的
     * {@code plans/PLAN.md}，本地文件系统模式没有远端命名空间，若共用根目录会让不同会话互相读到
     * 计划与工作区文件。身份段做严格白名单归一，避免路径穿越。
     */
    static Path resolveWorkspace(String base, String userId, String sessionId) {
        String user = safeSegment(userId, ANONYMOUS);
        String session = safeSegment(sessionId, "default");
        return Path.of(base).resolve(user).resolve(session).toAbsolutePath().normalize();
    }

    private static String safeSegment(String value, String fallback) {
        String raw = value == null || value.isBlank() ? fallback : value.trim();
        String encoded = java.util.Base64.getUrlEncoder().withoutPadding()
                .encodeToString(raw.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        if (encoded.length() <= 160) {
            return encoded;
        }
        try {
            byte[] digest = java.security.MessageDigest.getInstance("SHA-256")
                    .digest(raw.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder(64);
            for (byte b : digest) {
                hex.append(String.format("%02x", b));
            }
            return hex.toString();
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }

    /** 业务专用只读子 Agent；内置 general-purpose 仍由框架保留。包内可见以便装配审计。 */
    SubagentDeclaration reviewerDeclaration() {
        return reviewerDeclarationInternal();
    }

    private SubagentDeclaration reviewerDeclarationInternal() {
        return SubagentDeclaration.builder()
                .name("requirement-reviewer")
                .description("只读核对需求单字段与审批要件，不执行任何写操作")
                .workspaceMode(WorkspaceMode.ISOLATED)
                .steps(3)
                .maxIters(3)
                .tools(REVIEWER_READ_ONLY_TOOLS)
                .inheritParentPermissions(true)
                .exposeToUser(false)
                .hidden(true)
                .inlineAgentsBody("你是需求核对助手，仅可读取工作区种子与调用只读需求查询工具；"
                        + "禁止输出内部工具名、子 Agent 标识、shell 命令或沙箱路径；核对失败时直接说明无法核对。")
                .build();
    }
}

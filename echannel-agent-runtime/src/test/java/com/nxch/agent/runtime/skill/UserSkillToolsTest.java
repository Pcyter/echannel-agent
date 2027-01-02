package com.nxch.agent.runtime.skill;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.nxch.agent.core.tool.Permission;
import com.nxch.agent.core.tool.ToolContext;
import com.nxch.agent.core.tool.ToolNotAllowedException;
import com.nxch.agent.runtime.config.AgentProperties;
import com.nxch.agent.runtime.config.AgentProperties.UserSkills;
import com.nxch.agent.runtime.dialogue.AuthorizingAgentTool;
import com.nxch.agent.runtime.dialogue.HarnessPermissionPolicy;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.slf4j.LoggerFactory;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** 任务 3.2/3.4/3.5：技能工具授权、fork 只落个人、写全局拒绝、策略清单与审计字段。 */
class UserSkillToolsTest {

    @TempDir
    Path base;

    private UserSkillStore userStore;
    private GlobalSkillStore globalStore;
    private UserSkillQueryTool queryTool;
    private UserSkillManageTool manageTool;
    private ListAppender<ILoggingEvent> auditCapture;

    private static final ToolContext CTX_A = new ToolContext(
            "u-001", null, List.of(), "local", "s-1", null, "tr-1");
    private static final ToolContext CTX_B = new ToolContext(
            "u-002", null, List.of(), "local", "s-2", null, "tr-2");

    @BeforeEach
    void setUp() throws Exception {
        Path userRoot = base.resolve("user-skills");
        Path globalRoot = base.resolve("skills-global");
        Files.createDirectories(userRoot);
        Files.createDirectories(globalRoot);
        AgentProperties properties = new AgentProperties(null, null, null, null, null, null, null,
                new UserSkills(true, userRoot.toString(), true, globalRoot.toString(),
                        0, 0, 0, 0, 0, 0, 0, 0, null, null));
        userStore = new UserSkillStore(properties, new SkillLocks());
        globalStore = new GlobalSkillStore(properties, new SkillLocks());
        SkillPackageValidator validator = new SkillPackageValidator(properties);
        queryTool = new UserSkillQueryTool(userStore, globalStore);
        manageTool = new UserSkillManageTool(userStore, globalStore, validator, new SkillAuditLogger());

        auditCapture = new ListAppender<>();
        auditCapture.start();
        ((Logger) LoggerFactory.getLogger("AUDIT")).addAppender(auditCapture);
    }

    @AfterEach
    void tearDown() {
        ((Logger) LoggerFactory.getLogger("AUDIT")).detachAppender(auditCapture);
    }

    private static String md(String name, String desc) {
        return "---\nname: " + name + "\ndescription: " + desc + "\n---\n# 正文\n";
    }

    @Test
    void queryToolIsReadOnly() {
        assertThat(queryTool.permission()).isEqualTo(Permission.READ_ONLY);
        assertThat(manageTool.permission()).isEqualTo(Permission.WRITE);
    }

    @Test
    void queryListMergesGlobalAndPersonalWithEffectiveOverride() throws Exception {
        globalStore.saveGlobalAtomic("deploy-nginx", Map.of("SKILL.md", md("deploy-nginx", "全局版").getBytes()));
        userStore.saveAtomic("u-001", "deploy-nginx", Map.of("SKILL.md", md("deploy-nginx", "个人版").getBytes()));
        userStore.saveAtomic("u-001", "sql-lint", Map.of("SKILL.md", md("sql-lint", "个人专属").getBytes()));

        var result = (java.util.Map<?, ?>) queryTool.invoke(
                new UserSkillQueryTool.Input("list", null, null), CTX_A).data();
        assertThat(result.get("skills")).isNotNull();
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> skills = (List<Map<String, Object>>) result.get("skills");
        assertThat(skills).extracting(s -> s.get("name")).containsExactlyInAnyOrder("deploy-nginx", "sql-lint");
        Map<String, Object> deploy = skills.stream()
                .filter(s -> "deploy-nginx".equals(s.get("name"))).findFirst().orElseThrow();
        assertThat(deploy.get("source")).isEqualTo("EFFECTIVE");
    }

    @Test
    void forkCopiesWholeGlobalDirToPersonalAndLeavesGlobalUntouched() throws Exception {
        globalStore.saveGlobalAtomic("deploy-nginx", Map.of(
                "SKILL.md", md("deploy-nginx", "全局版").getBytes(),
                "scripts/run.sh", "echo hi".getBytes()));
        byte[] globalSkillMdBefore = Files.readAllBytes(
                globalStore.globalDir().resolve("deploy-nginx").resolve("SKILL.md"));

        var result = manageTool.invoke(
                new UserSkillManageTool.Input("fork", "deploy-nginx", null, null, null, null, null, "伪造userId"), CTX_A);
        assertThat(result.summary()).contains("已 fork");

        // 个人目录出现副本，全局目录零变化
        assertThat(userStore.load("u-001", "deploy-nginx")).isNotNull();
        assertThat(Files.readAllBytes(globalStore.globalDir().resolve("deploy-nginx").resolve("SKILL.md")))
                .isEqualTo(globalSkillMdBefore);
        // fork 后个人 get 拿到的是个人版（同名个人覆盖全局）
        var detail = (java.util.Map<?, ?>) queryTool.invoke(
                new UserSkillQueryTool.Input("get", "deploy-nginx", null), CTX_A).data();
        assertThat(detail.get("description")).isEqualTo("全局版");
        // 入参伪造 userId 不影响：用户 B 看不到 A 的 fork
        assertThat(userStore.load("u-002", "deploy-nginx")).isNull();
    }

    @Test
    void writeActionRejectedWithoutAuthorizationAndAllowedAfter() throws Exception {
        // 未授权：AuthorizingAgentTool 拒绝（中文「需要授权」），工具不被调用
        AuthorizingAgentTool denied = new AuthorizingAgentTool(manageTool, Set.of(), CTX_A);
        assertThatThrownBy(() -> invokeCheckPermission(denied))
                .isInstanceOf(ToolNotAllowedException.class)
                .hasMessageContaining("授权");
        // 授权后：create 落盘
        AuthorizingAgentTool allowed = new AuthorizingAgentTool(manageTool, Set.of("user_skill_manage"), CTX_A);
        invokeCheckPermission(allowed);
        manageTool.invoke(new UserSkillManageTool.Input("create", null,
                md("demo-skill", "说明"), null, null, null, null, null), CTX_A);
        assertThat(userStore.load("u-001", "demo-skill")).isNotNull();
    }

    /** checkPermission 为 dialogue 包级可见，测试经反射调用（仅测试便利，不改变生产路径）。 */
    private static void invokeCheckPermission(AuthorizingAgentTool tool) throws Exception {
        var method = AuthorizingAgentTool.class.getDeclaredMethod("checkPermission");
        method.setAccessible(true);
        try {
            method.invoke(tool);
        } catch (java.lang.reflect.InvocationTargetException e) {
            throw (Exception) e.getCause();
        }
    }

    @Test
    void globalWriteIntentIsRejectedWithForkGuidance() {
        assertThatThrownBy(() -> manageTool.invoke(
                new UserSkillManageTool.Input("update_global", "deploy-nginx",
                        md("deploy-nginx", "x"), null, null, null, null, null), CTX_A))
                .isInstanceOf(ToolNotAllowedException.class)
                .hasMessageContaining("全局技能由管理员维护");
        // 全局目录零写入
        assertThat(globalStore.listGlobal()).isEmpty();
    }

    @Test
    void crossUserAccessAndUnknownActionAreRejected() throws Exception {
        userStore.saveAtomic("u-001", "demo-skill", Map.of("SKILL.md", md("demo-skill", "A 的").getBytes()));
        // 用户 B 对 A 的技能做写操作 → 按 B 的目录解析，找不到即拒
        assertThatThrownBy(() -> manageTool.invoke(
                new UserSkillManageTool.Input("delete", "demo-skill", null, null, null, null, null, null), CTX_B))
                .isInstanceOf(ToolNotAllowedException.class)
                .hasMessageContaining("技能不存在");
        assertThat(userStore.load("u-001", "demo-skill")).isNotNull();
        // 未知动作
        assertThatThrownBy(() -> manageTool.invoke(
                new UserSkillManageTool.Input("hack", "demo-skill", null, null, null, null, null, null), CTX_A))
                .isInstanceOf(ToolNotAllowedException.class)
                .hasMessageContaining("未知动作");
    }

    @Test
    void policyListsSkillToolsInRightBuckets() {
        // 只读工具默认放行；写工具须显式授权
        assertThat(HarnessPermissionPolicy.READ_ONLY_TOOLS).contains("user_skill_query");
        assertThat(HarnessPermissionPolicy.WRITE_TOOLS).contains("user_skill_manage");
        // 授权场景：写工具 ALLOW
        var granted = HarnessPermissionPolicy.forAllowedTools(List.of("user_skill_manage"), false);
        assertThat(granted.toString()).contains("user_skill_manage");
        // 未授权场景：不产生 ALLOW 规则，仍为默认拒绝
        var ungranted = HarnessPermissionPolicy.forAllowedTools(List.of(), false);
        assertThat(HarnessPermissionPolicy.ALWAYS_DENY_TOOLS).doesNotContain("user_skill_manage");
        assertThat(granted).isNotEqualTo(ungranted);
    }

    @Test
    void auditRecordsUserIdNameSourceTraceIdResult() throws Exception {
        auditCapture.list.clear();
        manageTool.invoke(new UserSkillManageTool.Input("create", null,
                md("audit-skill", "说明"), null, null, null, null, null), CTX_A);
        assertThat(auditCapture.list).isNotEmpty();
        String line = auditCapture.list.get(auditCapture.list.size() - 1).getFormattedMessage();
        assertThat(line).contains("userId=u-001").contains("skill=audit-skill")
                .contains("source=CHAT_CREATE").contains("traceId=tr-1").contains("result=SUCCESS");
        // 审计不含正文与绝对路径
        assertThat(line).doesNotContain("# 正文").doesNotContain("user-skills");
    }
}

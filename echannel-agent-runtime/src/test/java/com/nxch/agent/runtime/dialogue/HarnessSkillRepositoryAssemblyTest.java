package com.nxch.agent.runtime.dialogue;

import com.nxch.agent.core.model.ModelGateway;
import com.nxch.agent.core.model.ModelResponse;
import com.nxch.agent.core.session.InMemorySessionStore;
import com.nxch.agent.core.session.SessionStore;
import com.nxch.agent.runtime.config.AgentProperties;
import com.nxch.agent.runtime.config.AgentProperties.UserSkills;
import com.nxch.agent.runtime.session.SessionBackedAgentStateStore;
import com.nxch.agent.runtime.skill.GlobalSkillStore;
import com.nxch.agent.runtime.skill.SkillLocks;
import com.nxch.agent.runtime.skill.UserSkillStore;
import io.agentscope.core.skill.AgentSkill;
import io.agentscope.core.state.AgentStateStore;
import io.agentscope.harness.agent.HarnessAgent;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/** 任务 3.1：双技能仓库按「先全局后个人」装配、同名个人版生效、目录缺失仍可构建。 */
class HarnessSkillRepositoryAssemblyTest {

    @TempDir
    Path base;

    private SessionStore sessionStore;
    private AgentStateStore stateStore;
    private AgentProperties properties;
    private UserSkillStore userStore;
    private GlobalSkillStore globalStore;
    private HarnessAgentFactory factory;

    private static final String SKILL_MD = "---\nname: deploy-nginx\ndescription: 部署技能\n---\n# 正文\n";

    @BeforeEach
    void setUp() throws Exception {
        Path userRoot = base.resolve("user-skills");
        Path globalRoot = base.resolve("skills-global");
        Files.createDirectories(userRoot);
        Files.createDirectories(globalRoot);
        AgentProperties testBase = AgentProperties.testDefaults();
        properties = new AgentProperties(testBase.env(), testBase.guard(), testBase.model(),
                testBase.session(), testBase.dialogue(), testBase.decomposition(), testBase.harness(),
                new UserSkills(true, userRoot.toString(), true, globalRoot.toString(),
                        0, 0, 0, 0, 0, 0, 0, 0, null, null));
        sessionStore = new InMemorySessionStore(120);
        stateStore = new SessionBackedAgentStateStore(sessionStore);
        SkillLocks locks = new SkillLocks();
        userStore = new UserSkillStore(properties, locks);
        globalStore = new GlobalSkillStore(properties, locks);
        factory = new HarnessAgentFactory(properties, stateStore,
                new HarnessWorkspaceSeed(properties), null, null, userStore, globalStore);
    }

    private HarnessAgent build(String userId, String sessionId) {
        AgentScopeModelAdapter adapter = new AgentScopeModelAdapter(
                (ModelGateway) (messages, options) -> ModelResponse.ok("{}", 0, 0, "stub"), "mock", 4096);
        return factory.create(adapter, new io.agentscope.core.tool.Toolkit(), "测试人格",
                Set.of(), 4, userId, sessionId);
    }

    @AfterEach
    void tearDown() {
        // agent 由各测试自行 close
    }

    @Test
    void personalSkillOverridesGlobalForSameNameAndOrderIsGlobalThenPersonal() throws Exception {
        globalStore.saveGlobalAtomic("deploy-nginx", Map.of("SKILL.md",
                SKILL_MD.replace("部署技能", "全局版描述").getBytes()));
        userStore.saveAtomic("u-001", "deploy-nginx", Map.of("SKILL.md",
                SKILL_MD.replace("部署技能", "个人版描述").getBytes()));

        HarnessAgent agent = build("u-001", "s-1");
        try {
            List<io.agentscope.core.skill.repository.AgentSkillRepository> repos = agent.getSkillRepositories();
            // 全局在前、个人在后；其后可能还有框架托管的工作区技能层（workspace/skills）
            assertThat(repos).hasSizeGreaterThanOrEqualTo(2);
            assertThat(repos.get(0)).isInstanceOf(io.agentscope.core.skill.repository.FileSystemSkillRepository.class);
            assertThat(repos.get(1)).isInstanceOf(io.agentscope.core.skill.repository.FileSystemSkillRepository.class);
            // 同名技能生效版来自个人目录
            AgentSkill effective = repos.get(1).getSkill("deploy-nginx");
            assertThat(effective).isNotNull();
            assertThat(String.valueOf(effective.getDescription())).contains("个人版描述");
            assertThat(effective.getOriginDir()).isPresent();
            assertThat(effective.getOriginDir().get().toAbsolutePath().normalize())
                    .isEqualTo(userStore.userDir("u-001").resolve("deploy-nginx"));
        } finally {
            agent.close();
        }
    }

    @Test
    void differentUsersGetDifferentPersonalRepositories() throws Exception {
        userStore.saveAtomic("u-001", "deploy-nginx", Map.of("SKILL.md", SKILL_MD.getBytes()));
        HarnessAgent agentA = build("u-001", "s-1");
        HarnessAgent agentB = build("u-002", "s-1");
        try {
            List<io.agentscope.core.skill.repository.AgentSkillRepository> reposA = agentA.getSkillRepositories();
            List<io.agentscope.core.skill.repository.AgentSkillRepository> reposB = agentB.getSkillRepositories();
            // A 的个人仓库（第 2 个 FileSystem 层）含 deploy-nginx；B 未装技能，个人层为空
            assertThat(reposA.get(1).getAllSkillNames()).contains("deploy-nginx");
            assertThat(reposB.get(1).getAllSkillNames()).doesNotContain("deploy-nginx");
        } finally {
            agentA.close();
            agentB.close();
        }
    }

    @Test
    void agentBuildsEvenWithoutSkillDirectories() throws Exception {
        // 两个技能目录都不存在（无任何技能）：构建不失败，仓库列表不含技能层或为空层
        Files.deleteIfExists(base.resolve("user-skills"));
        Files.deleteIfExists(base.resolve("skills-global"));
        HarnessAgent agent = build("u-001", "s-1");
        try {
            assertThat(agent.getSkillRepositories()).isNotNull();
        } finally {
            agent.close();
        }
    }
}

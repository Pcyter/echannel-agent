package com.nxch.agent.app.service;

import com.nxch.agent.common.auth.AuthContext;
import com.nxch.agent.common.auth.AuthDeniedException;
import com.nxch.agent.runtime.config.AgentProperties;
import com.nxch.agent.runtime.config.AgentProperties.UserSkills;
import com.nxch.agent.runtime.skill.GlobalSkillStore;
import com.nxch.agent.runtime.skill.SkillAuditLogger;
import com.nxch.agent.runtime.skill.SkillLocks;
import com.nxch.agent.runtime.skill.SkillPackageValidator;
import com.nxch.agent.runtime.skill.UserSkillStore;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** 任务 4.1/4.3：上传校验、同名 409、覆盖原子、启停/删除确认与匿名拒绝。 */
class UserSkillServiceTest {

    @TempDir
    Path base;

    private UserSkillService service;
    private UserSkillStore userStore;

    private static final String MD = "---\nname: demo-skill\ndescription: 说明\n---\n# 正文\n";

    @BeforeEach
    void setUp() throws Exception {
        Path userRoot = base.resolve("user-skills");
        Path globalRoot = base.resolve("skills-global");
        Files.createDirectories(userRoot);
        Files.createDirectories(globalRoot);
        AgentProperties properties = new AgentProperties(null, null, null, null, null, null, null,
                new UserSkills(true, userRoot.toString(), true, globalRoot.toString(),
                        0, 0, 0, 0, 0, 0, 0, 0, null, null));
        SkillLocks locks = new SkillLocks();
        userStore = new UserSkillStore(properties, locks);
        service = new UserSkillService(userStore,
                new GlobalSkillStore(properties, locks),
                new SkillPackageValidator(properties),
                new SkillAuditLogger());
    }

    @AfterEach
    void clear() {
        AuthContext.clear();
    }

    @Test
    void anonymousUploadIsRejectedWithZeroWrite() {
        assertThatThrownBy(() -> service.upload("", "x.md", MD.getBytes(), false))
                .isInstanceOf(AuthDeniedException.class)
                .satisfies(e -> assertThat(((AuthDeniedException) e).getCode()).isEqualTo(1013));
        assertThat(userStore.list("u-001")).isEmpty();
    }

    @Test
    void uploadValidMdPersistsAndReturnsSummary() {
        var summary = service.upload("u-001", "任意文件名.md", MD.getBytes(), false);
        assertThat(summary.name()).isEqualTo("demo-skill");
        assertThat(userStore.load("u-001", "demo-skill")).isNotNull();
    }

    @Test
    void invalidPackageRejected4xx() {
        assertThatThrownBy(() -> service.upload("u-001", "bad.md",
                "---\nname: BAD NAME\ndescription: x\n---\nbody".getBytes(), false))
                .isInstanceOf(ResponseStatusException.class)
                .satisfies(e -> assertThat(((ResponseStatusException) e).getStatusCode())
                        .isEqualTo(HttpStatus.BAD_REQUEST));
    }

    @Test
    void sameNameConflictReturns409WithExistingSummary() throws Exception {
        service.upload("u-001", "a.md", MD.getBytes(), false);
        assertThatThrownBy(() -> service.upload("u-001", "b.md",
                MD.replace("说明", "新说明").getBytes(), false))
                .isInstanceOf(UserSkillService.SkillNameConflictException.class)
                .satisfies(e -> assertThat(((UserSkillService.SkillNameConflictException) e)
                        .existing.description()).isEqualTo("说明"));
        // 首次 409 不落盘：内容仍是旧版
        assertThat(userStore.load("u-001", "demo-skill").description()).isEqualTo("说明");
        // overwrite=true 原子替换
        service.upload("u-001", "b.md", MD.replace("说明", "新说明").getBytes(), true);
        assertThat(userStore.load("u-001", "demo-skill").description()).isEqualTo("新说明");
    }

    @Test
    void deleteRequiresConfirmAndNotFoundIs404() throws Exception {
        service.upload("u-001", "a.md", MD.getBytes(), false);
        assertThatThrownBy(() -> service.delete("u-001", "demo-skill", false))
                .isInstanceOf(ResponseStatusException.class)
                .satisfies(e -> assertThat(((ResponseStatusException) e).getStatusCode())
                        .isEqualTo(HttpStatus.BAD_REQUEST));
        assertThatThrownBy(() -> service.delete("u-002", "demo-skill", true))
                .isInstanceOf(ResponseStatusException.class)
                .satisfies(e -> assertThat(((ResponseStatusException) e).getStatusCode())
                        .isEqualTo(HttpStatus.NOT_FOUND));
        service.delete("u-001", "demo-skill", true);
        assertThat(userStore.load("u-001", "demo-skill")).isNull();
    }
}

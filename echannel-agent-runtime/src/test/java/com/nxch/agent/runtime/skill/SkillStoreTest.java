package com.nxch.agent.runtime.skill;

import com.nxch.agent.runtime.config.AgentProperties;
import com.nxch.agent.runtime.config.AgentProperties.UserSkills;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** 任务 1.4/1.4b/1.5：个人/全局 store 增删改查、trash 恢复、配额与并发覆盖。 */
class SkillStoreTest {

    @TempDir
    Path base;

    private AgentProperties properties;
    private SkillLocks locks;
    private UserSkillStore userStore;
    private GlobalSkillStore globalStore;

    @BeforeEach
    void setUp() throws IOException {
        Path userRoot = base.resolve("user-skills");
        Path globalRoot = base.resolve("skills-global");
        Files.createDirectories(userRoot);
        Files.createDirectories(globalRoot);
        UserSkills us = new UserSkills(true, userRoot.toString(), true, globalRoot.toString(),
                0, 0, 0, 0, 0, 0, 0, 0, null, null);
        properties = new AgentProperties(null, null, null, null, null, null, null, us);
        locks = new SkillLocks();
        userStore = new UserSkillStore(properties, locks);
        globalStore = new GlobalSkillStore(properties, locks);
    }

    private static Map<String, byte[]> skillFiles(String body) {
        return Map.of("SKILL.md", ("---\nname: demo-skill\n---\n" + body).getBytes());
    }

    @Test
    void userSkillCrudRoundTrip() throws IOException {
        userStore.saveAtomic("u-001", "demo-skill", skillFiles("正文 A"));
        Path dir = userStore.ownerDir("u-001").resolve("demo-skill");
        assertThat(Files.readString(dir.resolve("SKILL.md"))).contains("正文 A");
        assertThat(userStore.isEnabled("u-001", "demo-skill")).isTrue();

        userStore.setEnabled("u-001", "demo-skill", false);
        assertThat(userStore.isEnabled("u-001", "demo-skill")).isFalse();

        userStore.saveAtomic("u-001", "demo-skill", skillFiles("正文 B"));
        assertThat(Files.readString(dir.resolve("SKILL.md"))).contains("正文 B");
        // 状态文件在覆盖写时随旧目录进 trash 后被清空，新目录无状态文件 → 重新启用
        assertThat(userStore.isEnabled("u-001", "demo-skill")).isTrue();
    }

    @Test
    void stateFileIsNeverExposedAsResourceOrCopiedByFork() {
        globalStore.saveAtomic(null, "demo-skill", skillFiles("正文 A"));
        globalStore.setEnabled(null, "demo-skill", false);

        SkillEntry entry = globalStore.load(null, "demo-skill");
        assertThat(entry.enabled()).isFalse();
        assertThat(entry.resourcePaths()).doesNotContain("skill.state.json");
        assertThat(entry.resources()).doesNotContainKey("skill.state.json");

        Map<String, byte[]> files = globalStore.readSkillFiles(null, "demo-skill");
        assertThat(files).doesNotContainKey("skill.state.json");
    }

    @Test
    void deleteMovesToTrashAndRestoreWorks() throws IOException {
        userStore.saveAtomic("u-001", "demo-skill", skillFiles("正文"));
        userStore.moveToTrash("u-001", "demo-skill");
        Path dir = userStore.ownerDir("u-001").resolve("demo-skill");
        assertThat(dir).doesNotExist();
        assertThat(userStore.restoreFromTrash("u-001", "demo-skill")).isTrue();
        assertThat(Files.readString(dir.resolve("SKILL.md"))).contains("正文");
    }

    @Test
    void anonymousUserIdIsRejectedForWrite() {
        assertThatThrownBy(() -> userStore.saveAtomic("", "demo-skill", skillFiles("x")))
                .isInstanceOf(SecurityException.class)
                .hasMessageContaining("SKILL_ANONYMOUS");
        assertThatThrownBy(() -> userStore.saveAtomic(null, "demo-skill", skillFiles("x")))
                .isInstanceOf(SecurityException.class);
    }

    @Test
    void differentUsersCannotSeeEachOthersSkills() throws IOException {
        userStore.saveAtomic("u-001", "demo-skill", skillFiles("A 的正文"));
        Path userBDir = userStore.ownerDir("u-002");
        assertThat(userBDir.resolve("demo-skill")).doesNotExist();
        // 归一后目录段不同，天然隔离
        assertThat(userStore.ownerDir("u-001").getFileName()).isNotEqualTo(userStore.ownerDir("u-002").getFileName());
    }

    @Test
    void globalSkillCrudRoundTrip() throws IOException {
        globalStore.saveAtomic(null, "deploy-nginx", skillFiles("全局正文"));
        Path dir = globalStore.globalDir().resolve("deploy-nginx");
        assertThat(Files.readString(dir.resolve("SKILL.md"))).contains("全局正文");

        globalStore.setEnabled(null, "deploy-nginx", false);
        assertThat(globalStore.isEnabled(null, "deploy-nginx")).isFalse();

        globalStore.moveToTrash(null, "deploy-nginx");
        assertThat(globalStore.restoreFromTrash(null, "deploy-nginx")).isTrue();
        assertThat(dir).exists();
    }

    @Test
    void failedAtomicSaveKeepsOldVersion() throws IOException {
        userStore.saveAtomic("u-001", "demo-skill", skillFiles("旧版"));
        Path dir = userStore.ownerDir("u-001").resolve("demo-skill");
        // 构造失败场景：文件集内含路径穿越条目，校验拒绝后旧版保留且暂存目录被清理
        assertThatThrownBy(() -> userStore.saveAtomic("u-001", "demo-skill",
                Map.of("SKILL.md", "x".getBytes(), "../escape.md", "y".getBytes())))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(Files.readString(dir.resolve("SKILL.md"))).contains("旧版");
        // 暂存目录已清理
        try (var listing = Files.list(userStore.ownerDir("u-001"))) {
            assertThat(listing.map(p -> p.getFileName().toString()))
                    .noneMatch(n -> n.startsWith(".tmp-"));
        }
    }

    @Test
    void concurrentOverwritesEndWithCompleteDirectory() throws InterruptedException, IOException {
        ExecutorService pool = Executors.newFixedThreadPool(20);
        CountDownLatch ready = new CountDownLatch(20);
        AtomicInteger failures = new AtomicInteger();
        for (int i = 0; i < 20; i++) {
            final int idx = i;
            pool.submit(() -> {
                ready.countDown();
                try {
                    ready.await();
                    userStore.saveAtomic("u-001", "demo-skill", skillFiles("并发-" + idx));
                } catch (Exception e) {
                    failures.incrementAndGet();
                }
            });
        }
        pool.shutdown();
        assertThat(pool.awaitTermination(60, TimeUnit.SECONDS)).isTrue();
        assertThat(failures.get()).isZero();
        Path dir = userStore.ownerDir("u-001").resolve("demo-skill");
        List<String> content = Files.readAllLines(dir.resolve("SKILL.md"));
        assertThat(content).hasSize(4).isNotNull();
        assertThat(content.get(3)).startsWith("并发-");
    }

    @Test
    void startupCleanupRemovesStaleTmpAndExpiredTrash() throws IOException {
        Path owner = userStore.ownerDir("u-001");
        Path staleTmp = owner.resolve(".tmp-stale");
        Files.createDirectories(staleTmp);
        userStore.cleanTransient("u-001");
        assertThat(staleTmp).doesNotExist();
        // 未过期 trash 保留
        userStore.saveAtomic("u-001", "demo-skill", skillFiles("x"));
        userStore.moveToTrash("u-001", "demo-skill");
        userStore.cleanTransient("u-001");
        try (var trash = Files.list(owner.resolve(".trash"))) {
            assertThat(trash.map(p -> p.getFileName().toString())).hasSize(1);
        }
    }
}

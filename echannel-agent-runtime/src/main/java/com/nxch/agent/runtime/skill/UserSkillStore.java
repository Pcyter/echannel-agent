package com.nxch.agent.runtime.skill;

import com.nxch.agent.runtime.config.AgentProperties;
import org.springframework.stereotype.Component;

import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Map;

/**
 * 任务 1.4：用户级技能存储（{@code <root>/<safeUserId>/}）。
 * 写操作必须带真实 userId；匿名身份（null/空白/anonymous）一律拒绝写入（规格「技能按用户持久化」）。
 */
@Component
public class UserSkillStore extends AbstractSkillStore {

    public UserSkillStore(AgentProperties properties, SkillLocks locks) {
        super(properties, locks);
    }

    @Override
    protected Path ownerDir(String userId) {
        requireRealUser(userId);
        return Path.of(userSkills().root()).toAbsolutePath().normalize()
                .resolve(SkillPathNormalizer.safeUserId(userId));
    }

    @Override
    protected String lockOwner(String userId) {
        return SkillPathNormalizer.safeUserId(userId);
    }

    /** 根目录（配置值，支持 USER_SKILLS_ROOT 覆盖）。 */
    public Path root() {
        return Paths.get(userSkills().root());
    }

    /** 任务 1.4 {@code userDir(userId)}：该用户技能根目录。 */
    public Path userDir(String userId) {
        return ownerDir(userId);
    }

    /** 单资源文件大小上限（对话工具 write_file 校验用）。 */
    public int userSkillsMaxFileBytes() {
        return userSkills().maxFileBytes();
    }

    /** 每用户技能数量配额（对话工具 create/fork 配额校验用）。 */
    public int userSkillsMaxSkillsPerUser() {
        return userSkills().maxSkillsPerUser();
    }

    /** 任务 1.4 {@code list(userId)}：该用户全部技能。 */
    public java.util.List<SkillEntry> list(String userId) {
        return super.list(userId);
    }

    /** 任务 1.4 {@code load(userId, name)}：单个技能只读模型。 */
    public SkillEntry load(String userId, String name) {
        return super.load(userId, name);
    }

    /** 任务 1.4 {@code delete}：删除 = 移入 trash，可恢复。 */
    public void delete(String userId, String name) {
        moveToTrash(userId, name);
    }

    /** 技能目录是否可写（多副本/只读挂载场景探测用）。 */
    public boolean isWritable(String userId) {
        requireRealUser(userId);
        Path dir = ownerDir(userId);
        try {
            java.nio.file.Files.createDirectories(dir);
            Path probe = dir.resolve(".write-probe-" + java.util.UUID.randomUUID());
            java.nio.file.Files.write(probe, new byte[0]);
            java.nio.file.Files.deleteIfExists(probe);
            return true;
        } catch (java.io.IOException e) {
            return false;
        }
    }

    private static void requireRealUser(String userId) {
        if (SkillPathNormalizer.isAnonymous(userId)) {
            throw new SecurityException("SKILL_ANONYMOUS: 技能写入需要真实用户身份");
        }
    }
}

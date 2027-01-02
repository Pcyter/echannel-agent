package com.nxch.agent.runtime.skill;

import io.agentscope.core.skill.AgentSkill;
import io.agentscope.core.skill.repository.FileSystemSkillRepository;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/**
 * 按启停状态过滤的技能仓库（任务 4b.4/6.1 停用语义落地）。
 * 框架 {@code FileSystemSkillRepository} 只认 {@code SKILL.md}，不识别项目自有的
 * {@value AbstractSkillStore#STATE_FILE}；若不在此层过滤，停用技能仍会被装配并匹配。
 * 继承FileSystemSkillRepository 以保持「先全局后个人」覆盖顺序、{@link AgentSkill#getOriginDir()}
 * 来源判定与既有仓库类型契约不变，仅对读取入口按状态过滤。
 */
public class EnabledSkillsRepository extends FileSystemSkillRepository {

    private final Path root;

    public EnabledSkillsRepository(Path root) {
        super(root, true);
        this.root = root;
    }

    /** 与 {@link AbstractSkillStore#isEnabled(String, String)} 同口径：无状态文件或空文件视为启用。 */
    public static boolean isEnabled(Path skillDir) {
        Path state = skillDir.resolve(AbstractSkillStore.STATE_FILE);
        if (!Files.isRegularFile(state)) {
            return true;
        }
        try {
            return Files.readString(state).trim().isEmpty();
        } catch (IOException e) {
            return true;
        }
    }

    private boolean enabled(String name) {
        return name != null && isEnabled(root.resolve(name));
    }

    @Override
    public AgentSkill getSkill(String name) {
        return enabled(name) ? super.getSkill(name) : null;
    }

    @Override
    public List<String> getAllSkillNames() {
        return super.getAllSkillNames().stream().filter(this::enabled).toList();
    }

    @Override
    public List<AgentSkill> getAllSkills() {
        return super.getAllSkills().stream()
                .filter(skill -> enabled(skill.getName())).toList();
    }

    @Override
    public boolean skillExists(String name) {
        return enabled(name) && super.skillExists(name);
    }
}

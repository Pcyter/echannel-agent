package com.nxch.agent.runtime.skill;

import com.nxch.agent.runtime.config.AgentProperties;
import org.springframework.stereotype.Component;

import java.nio.file.Path;

/**
 * 任务 1.4b：全局技能存储（{@code <globalRoot>/}，全体用户共享、只读使用）。
 * 运行时装配时以只读仓库句柄接入（{@code setWriteable(false)}，见任务 3.1）；
 * 本 store 是「admin 可写句柄」——写操作仅由带 {@code @RequireRole("ADMIN")} 的管理员接口
 * 或内部 token 通道触发，对话内工具永远只读指向（见 design D10）。
 */
@Component
public class GlobalSkillStore extends AbstractSkillStore {

    public GlobalSkillStore(AgentProperties properties, SkillLocks locks) {
        super(properties, locks);
    }

    /** 全局技能根目录（配置值，支持 USER_SKILLS_GLOBAL_ROOT 覆盖）。 */
    public Path globalDir() {
        return Path.of(userSkills().globalRoot()).toAbsolutePath().normalize();
    }

    @Override
    protected Path ownerDir(String userId) {
        return globalDir();
    }

    @Override
    protected String lockOwner(String userId) {
        return SkillLocks.GLOBAL_OWNER;
    }

    // ---- 任务 1.4b 点名别名（全局作用域，userId 参数恒为 null，全局无用户隔离）----

    /** 任务 1.4b {@code listGlobal()}：全局全部技能。 */
    public java.util.List<SkillEntry> listGlobal() {
        return super.list(null);
    }

    /** 任务 1.4b {@code loadGlobal(name)}：单个全局技能只读模型。 */
    public SkillEntry loadGlobal(String name) {
        return super.load(null, name);
    }

    /** 任务 1.4b {@code saveGlobalAtomic(name, files)}：全局原子写（admin 可写句柄）。 */
    public void saveGlobalAtomic(String name, java.util.Map<String, byte[]> files) {
        super.saveAtomic(null, name, files);
    }

    /** 任务 1.4b {@code setGlobalEnabled}。 */
    public void setGlobalEnabled(String name, boolean enabled) {
        super.setEnabled(null, name, enabled);
    }

    /** 任务 1.4b {@code deleteGlobal}：删除全局技能 = 移入全局 trash，可恢复。 */
    public void deleteGlobal(String name) {
        super.moveToTrash(null, name);
    }
}

package com.nxch.agent.runtime.skill;

import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Supplier;

/**
 * 任务 1.5：按 用户/全局 + 技能名 的 striped lock，保证同一技能的写操作串行，
 * 不同技能互不阻塞。键为 {@code <owner>/<name>}，owner 为归一后的 userId 或固定 {@code global} 段。
 *
 * <p>单机 JVM 实现；多副本部署时须替换为 Redis 分布式锁（沿用
 * {@code nxch:agent:skill-lock:} 前缀与 {@code SET NX PX} 语义，见 design D5 多副本说明），
 * 接口形状（{@link #runExclusive}）不变。
 */
public final class SkillLocks {

    /** 全局技能层的固定锁段。 */
    public static final String GLOBAL_OWNER = "global";

    private final ConcurrentHashMap<String, ReentrantLock> locks = new ConcurrentHashMap<>();

    private ReentrantLock lockFor(String owner, String name) {
        return locks.computeIfAbsent(owner + "/" + name, key -> new ReentrantLock());
    }

    /** 在该技能的独占锁内执行无返回写操作。 */
    public void runExclusive(String owner, String name, Runnable action) {
        ReentrantLock lock = lockFor(owner, name);
        lock.lock();
        try {
            action.run();
        } finally {
            lock.unlock();
        }
    }

    /** 在该技能的独占锁内执行带返回写操作。 */
    public <T> T withLock(String owner, String name, Supplier<T> action) {
        ReentrantLock lock = lockFor(owner, name);
        lock.lock();
        try {
            return action.get();
        } finally {
            lock.unlock();
        }
    }
}

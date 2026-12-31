package com.nxch.agent.core.runtime;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

/**
 * 一轮活动对话的控制句柄：协作式取消与运行中插话队列。
 *
 * <p>由编排层创建并按活动轮持有，运行时读取取消标志/排空插话；客户端通过
 * {@link #offer(String)} 提交插话，登记 {@link InterjectionUpdate} 监听者后
 * 可按 QUEUED / APPLIED / UNMERGED / REJECTED 状态回传给前端。</p>
 */
public final class TurnControl {

    public static final int DEFAULT_INTERJECTION_CAPACITY = 8;

    private final boolean interjectionEnabled;
    private final int interjectionCapacity;
    private final AtomicBoolean cancelled = new AtomicBoolean();
    private final AtomicBoolean ended = new AtomicBoolean();
    private final AtomicBoolean writeOccurred = new AtomicBoolean();
    private final AtomicInteger seqGenerator = new AtomicInteger();
    private final ConcurrentLinkedQueue<InterjectionUpdate> pending = new ConcurrentLinkedQueue<>();

    private volatile Runnable cancelAction = () -> { };
    private volatile Consumer<String> interruptAction = text -> { };
    private volatile Consumer<InterjectionUpdate> listener = update -> { };

    public TurnControl(boolean interjectionEnabled, int interjectionCapacity) {
        this.interjectionEnabled = interjectionEnabled;
        this.interjectionCapacity = interjectionCapacity > 0 ? interjectionCapacity : DEFAULT_INTERJECTION_CAPACITY;
    }

    public TurnControl(boolean interjectionEnabled) {
        this(interjectionEnabled, DEFAULT_INTERJECTION_CAPACITY);
    }

    /** 无插话、无需取消动作的占位控制（同步/测试路径）。 */
    public static TurnControl disabled() {
        return new TurnControl(false, DEFAULT_INTERJECTION_CAPACITY);
    }

    public boolean isInterjectionEnabled() {
        return interjectionEnabled;
    }

    public void bindCancelAction(Runnable action) {
        this.cancelAction = action == null ? () -> { } : action;
        if (cancelled.get()) {
            this.cancelAction.run();
        }
    }

    public void bindInterruptAction(Consumer<String> action) {
        this.interruptAction = action == null ? text -> { } : action;
    }

    public void setListener(Consumer<InterjectionUpdate> listener) {
        this.listener = listener == null ? update -> { } : listener;
    }

    public boolean isCancelled() {
        return cancelled.get();
    }

    /** 本轮是否已结束（正常完成/降级/取消均由运行时在出口关闭）。 */
    public boolean isEnded() {
        return ended.get();
    }

    /**
     * 关闭本轮：之后到达的插话一律拒绝，仍留在队列中的插话标记为未并入。
     * 由运行时在出口（正常/取消/异常）调用，幂等。
     */
    public void close() {
        ended.set(true);
        markUnmerged();
    }

    /** 本轮是否已成功执行过写操作（取消时如实回传给前端，不做回滚）。 */
    public boolean writeOccurred() {
        return writeOccurred.get();
    }

    public void markWriteOccurred() {
        writeOccurred.set(true);
    }

    /** 置取消标志只触发一次；返回 false 表示此前已取消。 */
    public boolean cancel() {
        if (!cancelled.compareAndSet(false, true)) {
            return false;
        }
        try {
            cancelAction.run();
        } catch (RuntimeException ignored) {
            // 取消动作失败不影响取消标志与终态收口
        }
        return true;
    }

    /**
     * 提交插话：入队并触发一次原生中断动作，返回 QUEUED / REJECTED 回执。
     * 已取消、已关闭或队列已满时拒绝并给出可读原因。
     */
    public synchronized InterjectionUpdate offer(String input) {
        if (!interjectionEnabled) {
            return reject(0, input, "当前运行模式暂不支持补充");
        }
        if (cancelled.get()) {
            return reject(0, input, "当前对话已停止，无法补充");
        }
        if (ended.get()) {
            return reject(0, input, "当前对话已结束，无法补充");
        }
        if (pending.size() >= interjectionCapacity) {
            return reject(0, input, "补充内容过多，请稍后再试");
        }
        int seq = seqGenerator.incrementAndGet();
        InterjectionUpdate update = new InterjectionUpdate(seq, input, InterjectionState.QUEUED, null, null);
        pending.add(update);
        try {
            interruptAction.accept(input);
        } catch (RuntimeException e) {
            pending.remove(update);
            return reject(seq, input, e.getMessage() == null ? "当前运行模式暂不支持补充" : e.getMessage());
        }
        listener.accept(update);
        return update;
    }

    /** 标记被安全策略拒绝（不进入队列、不进入上下文）。 */
    public InterjectionUpdate reject(int seq, String input, String reason) {
        int actual = seq > 0 ? seq : seqGenerator.incrementAndGet();
        InterjectionUpdate update = new InterjectionUpdate(actual, input, InterjectionState.REJECTED, null, reason);
        listener.accept(update);
        return update;
    }

    /** 是否仍有待合并插话，供运行循环决定是否在检查点重入。 */
    public boolean hasPending() {
        return !pending.isEmpty();
    }

    /** 运行时在安全检查点取走全部待合并插话（保持提交顺序）。 */
    public List<InterjectionUpdate> drainPending() {
        List<InterjectionUpdate> drained = new ArrayList<>();
        InterjectionUpdate next;
        while ((next = pending.poll()) != null) {
            drained.add(next);
        }
        return drained;
    }

    /** 合并成功后回传 APPLIED 状态。 */
    public void markApplied(List<InterjectionUpdate> items, String checkpoint) {
        if (items == null) {
            return;
        }
        for (InterjectionUpdate item : items) {
            listener.accept(new InterjectionUpdate(item.seq(), item.input(),
                    InterjectionState.APPLIED, checkpoint, null));
        }
    }

    /** 当前轮结束时仍留在队列中的插话标记为未并入。 */
    public void markUnmerged() {
        InterjectionUpdate next;
        while ((next = pending.poll()) != null) {
            listener.accept(new InterjectionUpdate(next.seq(), next.input(),
                    InterjectionState.UNMERGED, null, "当前轮已结束，补充未并入"));
        }
    }
}

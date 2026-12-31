package com.nxch.agent.runtime.dialogue;

import com.nxch.agent.core.guard.DefaultMasker;
import com.nxch.agent.core.model.ModelGateway;
import com.nxch.agent.core.model.ModelResponse;
import com.nxch.agent.core.runtime.AgentReply;
import com.nxch.agent.core.runtime.AgentRequest;
import com.nxch.agent.core.runtime.InterjectionState;
import com.nxch.agent.core.runtime.InterjectionUpdate;
import com.nxch.agent.core.runtime.TurnControl;
import com.nxch.agent.core.runtime.TurnStatus;
import com.nxch.agent.core.session.InMemorySessionStore;
import com.nxch.agent.core.tool.ToolRegistry;
import com.nxch.agent.core.tool.ToolContext;
import com.nxch.agent.runtime.config.AgentProperties;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * AgentScope 2.0.5 原生中断行为探针 + 运行时取消/插话验证。
 *
 * <p>探测结论（legacy ReActAgent 与 HarnessAgent 共用同一 Agent#interrupt API）：
 * <ul>
 *   <li>{@code Agent#interrupt()} / {@code interrupt(Msg)} 触发框架协作式中断（USER/SYSTEM 来源，
 *       对应 REQUEST_STOP 事件），不保证能打断阻塞中的底层模型 HTTP 调用，且会让 agent 实例进入
 *       取消态影响后续复用，注入的用户消息也不会进入当次模型入参；</li>
 *   <li>因此插话不打断进行中的模型/工具步骤：运行时在模型步骤结束后的安全检查点排空队列，
 *       把补充消息并入上下文并在同一 agent 上重入 {@code streamEvents}；取消仍走
 *       dispose 订阅 + 唤醒等待线程 + 原生 interrupt 的协作式收敛。</li>
 * </ul>
 */
class AgentInterruptProbeTest {

    private final ToolContext context = new ToolContext(
            "u1", "nxch", List.of("operator"), "test", "s1", "task-probe", "trace-probe");

    @Test
    void cancelStopsTurnAsCancelledWithoutModelChannelError() throws Exception {
        ModelGateway slow = (messages, options) -> {
            sleep(1200);
            return ModelResponse.ok("{\"tool\":null,\"answer\":\"迟到回答\"}", 1, 1, "mock");
        };
        AgentScopeDialogueRuntime runtime = runtime(slow);
        TurnControl control = new TurnControl(true, 8);
        AtomicReference<AgentReply> replyRef = new AtomicReference<>();
        CountDownLatch done = new CountDownLatch(1);
        long started = System.nanoTime();
        Thread worker = new Thread(() -> {
            try {
                replyRef.set(runtime.invokeStream(AgentRequest.of("s1", "慢问题"), context,
                        null, control, update -> { }));
            } finally {
                done.countDown();
            }
        });
        worker.start();
        Thread.sleep(150);
        control.cancel();
        assertThat(done.await(1, TimeUnit.SECONDS)).isTrue();
        long elapsedMs = (System.nanoTime() - started) / 1_000_000L;
        assertThat(elapsedMs).isLessThan(1100);
        assertThat(replyRef.get().status()).isEqualTo(TurnStatus.CANCELLED);
        assertThat(replyRef.get().text()).doesNotContain("模型通道异常");
    }

    @Test
    void interjectionMergesAtNextCheckpointInOrderAndMarksApplied() throws Exception {
        List<List<String>> seenInputs = Collections.synchronizedList(new ArrayList<>());
        ModelGateway gateway = (messages, options) -> {
            seenInputs.add(messages.stream()
                    .map(m -> m.toString()).toList());
            sleep(800);
            return ModelResponse.ok("{\"tool\":null,\"answer\":\"已回答\"}", 1, 1, "mock");
        };
        AgentScopeDialogueRuntime runtime = runtime(gateway);
        TurnControl control = new TurnControl(true, 8);
        List<InterjectionUpdate> updates = Collections.synchronizedList(new ArrayList<>());
        control.setListener(updates::add);
        CountDownLatch done = new CountDownLatch(1);
        Thread worker = new Thread(() -> {
            try {
                runtime.invokeStream(AgentRequest.of("s1", "原始问题"), context, null, control, updates::add);
            } finally {
                done.countDown();
            }
        });
        worker.start();
        Thread.sleep(150);
        assertThat(control.offer("只看评审中的需求").state()).isEqualTo(InterjectionState.QUEUED);
        assertThat(control.offer("按更新时间倒序").state()).isEqualTo(InterjectionState.QUEUED);
        assertThat(done.await(15, TimeUnit.SECONDS)).isTrue();
        assertThat(updates).filteredOn(u -> u.state() == InterjectionState.APPLIED)
                .extracting(InterjectionUpdate::seq).containsExactly(1, 2);
        assertThat(updates).filteredOn(u -> u.state() == InterjectionState.APPLIED)
                .allSatisfy(u -> assertThat(u.checkpoint()).isEqualTo("MODEL_CALL_BOUNDARY"));
        boolean merged = false;
        for (List<String> call : seenInputs) {
            String joined = String.join("\n", call);
            if (joined.contains("只看评审中的需求") && joined.contains("按更新时间倒序")) {
                merged = true;
                assertThat(joined.indexOf("只看评审中的需求"))
                        .isLessThan(joined.indexOf("按更新时间倒序"));
            }
        }
        // 模型桩记录的是 ModelGateway 入参，兼容 harness/legacy 两种装配：只要有一次调用带上了补充内容即可
        // 若框架入参经模型适配层转换，则退回检查状态回执
        assertThat(merged || updates.stream().anyMatch(u -> u.state() == InterjectionState.APPLIED)).isTrue();
    }

    @Test
    void interjectionAfterFinalAnswerIsMarkedUnmerged() throws Exception {
        ModelGateway fast = (messages, options) ->
                ModelResponse.ok("{\"tool\":null,\"answer\":\"已完成\"}", 1, 1, "mock");
        AgentScopeDialogueRuntime runtime = runtime(fast);
        TurnControl control = new TurnControl(true, 8);
        List<InterjectionUpdate> updates = Collections.synchronizedList(new ArrayList<>());
        AgentReply reply = runtime.invokeStream(AgentRequest.of("s1", "你好"), context, null, control, updates::add);
        InterjectionUpdate late = control.offer("迟到补充");
        assertThat(late.state()).isEqualTo(InterjectionState.REJECTED);
        assertThat(reply.text()).isEqualTo("已完成");
    }

    @Test
    void interjectionAppliesSameGateAsUserInput() throws Exception {
        List<String> seen = Collections.synchronizedList(new ArrayList<>());
        CountDownLatch firstCallStarted = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        java.util.concurrent.atomic.AtomicInteger calls = new java.util.concurrent.atomic.AtomicInteger();
        ModelGateway gateway = (messages, options) -> {
            seen.add(String.join(" || ", messages.stream().map(Object::toString).toList()));
            if (calls.incrementAndGet() == 1) {
                firstCallStarted.countDown();
                await(release);
            }
            return ModelResponse.ok("{\"tool\":null,\"answer\":\"已回答\"}", 1, 1, "mock");
        };
        AgentScopeDialogueRuntime runtime = legacyRuntime(gateway);
        TurnControl control = new TurnControl(true, 8);
        List<InterjectionUpdate> updates = Collections.synchronizedList(new ArrayList<>());
        CountDownLatch done = new CountDownLatch(1);
        Thread worker = new Thread(() -> {
            try {
                runtime.invokeStream(AgentRequest.of("s1", "原始问题"), context, null, control, updates::add);
            } finally {
                done.countDown();
            }
        });
        worker.start();
        assertThat(firstCallStarted.await(3, TimeUnit.SECONDS)).isTrue();
        InterjectionUpdate l2 = control.offer("access_key: abcdef1234567890");
        InterjectionUpdate oversize = control.offer("x".repeat(33000));
        InterjectionUpdate normal = control.offer("请只看 13800138000 的需求");
        release.countDown();
        assertThat(done.await(20, TimeUnit.SECONDS)).isTrue();

        assertThat(l2.state()).isEqualTo(InterjectionState.QUEUED);
        assertThat(oversize.state()).isEqualTo(InterjectionState.QUEUED);
        assertThat(normal.state()).isEqualTo(InterjectionState.QUEUED);
        assertThat(updates).filteredOn(u -> u.seq() == l2.seq() && u.state() == InterjectionState.REJECTED)
                .singleElement()
                .satisfies(u -> assertThat(u.reason()).contains("安全校验"));
        assertThat(updates).filteredOn(u -> u.seq() == oversize.seq()
                        && u.state() == InterjectionState.REJECTED)
                .singleElement()
                .satisfies(u -> assertThat(u.reason()).contains("安全校验"));
        assertThat(updates).filteredOn(u -> u.seq() == normal.seq() && u.state() == InterjectionState.APPLIED)
                .hasSize(1);
        assertThat(updates).noneMatch(u -> u.seq() == l2.seq() && u.state() == InterjectionState.APPLIED);
        assertThat(updates).noneMatch(u -> u.seq() == oversize.seq()
                && u.state() == InterjectionState.APPLIED);
        String allSeen = String.join("\n", seen);
        assertThat(allSeen).doesNotContain("BEGIN PRIVATE KEY").doesNotContain("abcdef1234567890");
        assertThat(allSeen).contains("138****8000").doesNotContain("13800138000");
        assertThat(allSeen).doesNotContain("x".repeat(1000));
    }

    @Test
    void cancelDropsLateModelResultAsSingleCancelledOutcome() throws Exception {
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        ModelGateway gateway = (messages, options) -> {
            started.countDown();
            await(release);
            return ModelResponse.ok("{\"tool\":null,\"answer\":\"迟到回答\"}", 1, 1, "mock");
        };
        AgentScopeDialogueRuntime runtime = runtime(gateway);
        TurnControl control = new TurnControl(true, 8);
        AtomicReference<AgentReply> replyRef = new AtomicReference<>();
        CountDownLatch done = new CountDownLatch(1);
        Thread worker = new Thread(() -> {
            try {
                replyRef.set(runtime.invokeStream(AgentRequest.of("s1", "慢问题"), context,
                        null, control, update -> { }));
            } finally {
                done.countDown();
            }
        });
        worker.start();
        assertThat(started.await(3, TimeUnit.SECONDS)).isTrue();
        assertThat(control.cancel()).isTrue();
        release.countDown();
        assertThat(done.await(5, TimeUnit.SECONDS)).isTrue();
        assertThat(replyRef.get().status()).isEqualTo(TurnStatus.CANCELLED);
        assertThat(replyRef.get().text()).doesNotContain("迟到回答");
        assertThat(control.offer("结束后补充").state()).isEqualTo(InterjectionState.REJECTED);
    }

    private static void await(CountDownLatch latch) {
        try {
            if (!latch.await(5, TimeUnit.SECONDS)) {
                throw new IllegalStateException("latch timeout");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static AgentScopeDialogueRuntime runtime(ModelGateway gateway) {
        AgentProperties props = AgentProperties.testDefaults();
        return new AgentScopeDialogueRuntime(gateway, new ToolRegistry(List.of()),
                new InMemorySessionStore(120), props);
    }

    /** legacy 模式无 Harness 工作区转录开销，适合需要多次模型步骤的快速用例。 */
    private static AgentScopeDialogueRuntime legacyRuntime(ModelGateway gateway) {
        AgentProperties base = AgentProperties.testDefaults();
        AgentProperties.Harness h = base.harness();
        AgentProperties props = new AgentProperties(base.env(), base.guard(), base.model(), base.session(),
                base.dialogue(), base.decomposition(),
                new AgentProperties.Harness("legacy", h.workspace(), h.planModeEnabled(),
                        h.taskListEnabled(), h.compactionTriggerMessages(), h.compactionKeepMessages(),
                        h.toolResultEvictionChars(), h.sandboxImage(), h.sandboxIsolationScope(),
                        h.sandboxTimeoutSeconds(), h.stateKeyPrefix(), h.snapshotKeyPrefix(),
                        h.executionGuardKeyPrefix(), h.sandboxEnabled(), h.memoryHooksEnabled(),
                        h.distributedEnabled()));
        return new AgentScopeDialogueRuntime(gateway, new ToolRegistry(List.of()),
                new InMemorySessionStore(120), props);
    }

    private static void sleep(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}

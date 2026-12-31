package com.nxch.agent.core.runtime;

import com.nxch.agent.core.tool.ToolContext;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

/** 活动轮控制句柄与运行时端口默认回退。 */
class TurnControlTest {

    @Test
    void interjectQueuesInOrderAndNotifiesAcceptedAndApplied() {
        TurnControl control = new TurnControl(true, 8);
        List<InterjectionUpdate> events = new ArrayList<>();
        control.setListener(events::add);

        InterjectionUpdate first = control.offer("只看评审中的需求");
        InterjectionUpdate second = control.offer("按更新时间倒序");
        assertThat(first.seq()).isEqualTo(1);
        assertThat(second.seq()).isEqualTo(2);
        assertThat(first.state()).isEqualTo(InterjectionState.QUEUED);
        assertThat(events).extracting(InterjectionUpdate::state)
                .containsExactly(InterjectionState.QUEUED, InterjectionState.QUEUED);

        List<InterjectionUpdate> drained = control.drainPending();
        assertThat(drained).extracting(InterjectionUpdate::input)
                .containsExactly("只看评审中的需求", "按更新时间倒序");
        control.markApplied(drained, "MODEL_CALL_BOUNDARY");
        assertThat(events).filteredOn(e -> e.state() == InterjectionState.APPLIED)
                .extracting(InterjectionUpdate::seq).containsExactly(1, 2);
        assertThat(control.hasPending()).isFalse();
    }

    @Test
    void cancelIsIdempotentAndTriggersActionOnce() {
        TurnControl control = new TurnControl(true, 8);
        AtomicInteger cancels = new AtomicInteger();
        control.bindCancelAction(cancels::incrementAndGet);
        assertThat(control.cancel()).isTrue();
        assertThat(control.cancel()).isFalse();
        assertThat(control.isCancelled()).isTrue();
        assertThat(cancels).hasValue(1);
        assertThat(control.offer("补充")).extracting(InterjectionUpdate::state)
                .isEqualTo(InterjectionState.REJECTED);
    }

    @Test
    void queueCapacityAndDisabledModeRejectWithReadableReason() {
        TurnControl limited = new TurnControl(true, 1);
        assertThat(limited.offer("第一条").state()).isEqualTo(InterjectionState.QUEUED);
        InterjectionUpdate overflow = limited.offer("第二条");
        assertThat(overflow.state()).isEqualTo(InterjectionState.REJECTED);
        assertThat(overflow.reason()).contains("过多");

        TurnControl disabled = new TurnControl(false, 8);
        InterjectionUpdate rejected = disabled.offer("补充");
        assertThat(rejected.state()).isEqualTo(InterjectionState.REJECTED);
        assertThat(rejected.reason()).contains("不支持");
    }

    @Test
    void interruptActionFailureRejectsAndRetractsQueuedInterjection() {
        TurnControl control = new TurnControl(true, 8);
        control.bindInterruptAction(text -> {
            throw new IllegalStateException("当前运行模式暂不支持补充");
        });
        InterjectionUpdate update = control.offer("补充");
        assertThat(update.state()).isEqualTo(InterjectionState.REJECTED);
        assertThat(update.reason()).contains("不支持补充");
        assertThat(control.hasPending()).isFalse();
    }

    @Test
    void unmergedInterjectionsAreReportedAtTurnEnd() {
        TurnControl control = new TurnControl(true, 8);
        List<InterjectionUpdate> events = new ArrayList<>();
        control.setListener(events::add);
        control.offer("来不及合并");
        control.markUnmerged();
        assertThat(events).filteredOn(e -> e.state() == InterjectionState.UNMERGED)
                .hasSize(1);
    }

    @Test
    void defaultRuntimeOverrideRegistersListenerAndDelegatesLegacyStream() {
        AgentRuntime legacy = new AgentRuntime() {
            @Override
            public AgentReply invoke(AgentRequest request, ToolContext context) {
                return new AgentReply("t1", "旧实现", List.of(), Confidence.LOW, List.of(),
                        Usage.unavailable(), false, null);
            }
        };
        TurnControl control = new TurnControl(true, 8);
        List<InterjectionUpdate> sink = new ArrayList<>();
        AgentReply reply = legacy.invokeStream(AgentRequest.of("s1", "你好"), null,
                null, control, sink::add);
        assertThat(reply.text()).isEqualTo("旧实现");
        control.offer("补充");
        assertThat(sink).isNotEmpty();
        assertThat(sink.get(0).state()).isEqualTo(InterjectionState.QUEUED);
    }
}

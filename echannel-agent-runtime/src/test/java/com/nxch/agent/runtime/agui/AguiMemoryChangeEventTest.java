package com.nxch.agent.runtime.agui;

import com.nxch.agent.core.agui.AguiProtocol.AguiEvent;
import com.nxch.agent.core.runtime.AgentReply;
import com.nxch.agent.core.runtime.Confidence;
import com.nxch.agent.core.runtime.MemoryChange;
import com.nxch.agent.core.runtime.Usage;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class AguiMemoryChangeEventTest {

    private AgentReply reply(List<MemoryChange> changes) {
        return new AgentReply("t1", "好的", List.of(), Confidence.HIGH, List.of(),
                Usage.unavailable(), false, null, null, null, null, changes);
    }

    @Test
    void runFinishedCarriesMemoryChangesInOutcome() {
        AgentReply reply = reply(List.of(
                new MemoryChange(MemoryChange.SAVED, "occupation", "职业", "需求分析师")));

        AguiEvent event = AguiEventMapper.finish("thread-1", "run-1", reply);

        assertThat(event.type()).isEqualTo("RUN_FINISHED");
        assertThat(event.outcome()).containsKey("memoryChanges");
        @SuppressWarnings("unchecked")
        List<MemoryChange> payload = (List<MemoryChange>) event.outcome().get("memoryChanges");
        assertThat(payload).singleElement().satisfies(change -> {
            assertThat(change.action()).isEqualTo("SAVED");
            assertThat(change.field()).isEqualTo("occupation");
            assertThat(change.label()).isEqualTo("职业");
        });
    }

    @Test
    void runFinishedOmitsMemoryChangesWhenEmpty() {
        AguiEvent event = AguiEventMapper.finish("thread-1", "run-1", reply(List.of()));
        assertThat(event.outcome()).doesNotContainKey("memoryChanges");
    }
}

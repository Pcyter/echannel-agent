package com.nxch.agent.core.model;

import com.nxch.agent.core.guard.DefaultDataClassifier;
import com.nxch.agent.core.guard.DefaultGatekeeper;
import com.nxch.agent.core.guard.DefaultMasker;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** 规则路由优先级、能力匹配与无视觉通道时的降级。 */
class RuleBasedModelRouterTest {

    @TempDir
    Path tempDir;

    private RoutingSnapshot snapshot() {
        DefaultGatekeeper gate = new DefaultGatekeeper(new DefaultDataClassifier("L1"),
                new DefaultMasker(), 32768);
        Map<String, GuardedModelGateway> channels = Map.of(
                "vision", new GuardedModelGateway(new StubRaw("vision", true), gate, event -> { }),
                "reasoning", new GuardedModelGateway(new StubRaw("reasoning", false), gate, event -> { }),
                "light", new GuardedModelGateway(new StubRaw("light", false), gate, event -> { }));
        Map<String, ModelEntry.SafeView> views = Map.of();
        return new RoutingSnapshot(channels, views, "vision", "reasoning", "light", "light");
    }

    private static final RuleBasedModelRouter ROUTER = new RuleBasedModelRouter();

    @Test
    void imageRoutesToVisionChannelWithBoundedFallback() {
        ModelMessage user = ModelMessage.withBlocks("user", "看图", List.of(
                ModelContentBlock.text("看图"),
                ModelContentBlock.imageUrl("data:image/png;base64,AAAA")));
        assertThat(ROUTER.candidates(List.of(user), snapshot(), ModelRouter.RoutingContext.defaultContext()))
                .containsExactly("vision", "light");
    }

    @Test
    void toolHintRoutesToReasoningChannel() {
        ModelMessage system = ModelMessage.system("可用工具：\n- query_requirements");
        assertThat(ROUTER.candidates(List.of(system, ModelMessage.user("查需求")),
                snapshot(), ModelRouter.RoutingContext.defaultContext()))
                .containsExactly("reasoning", "light");
    }

    @Test
    void explicitReasoningContextOverridesLightweight() {
        assertThat(ROUTER.candidates(List.of(ModelMessage.user("分析架构")),
                snapshot(), new ModelRouter.RoutingContext(true)))
                .containsExactly("reasoning", "light");
    }

    @Test
    void plainTextRoutesToLightweight() {
        assertThat(ROUTER.candidates(List.of(ModelMessage.user("你好")),
                snapshot(), ModelRouter.RoutingContext.defaultContext()))
                .containsExactly("light");
    }

    @Test
    void noVisionChannelDoesNotSendImageToTextChannel() {
        DefaultGatekeeper gate = new DefaultGatekeeper(new DefaultDataClassifier("L1"),
                new DefaultMasker(), 32768);
        RoutingSnapshot textOnly = new RoutingSnapshot(
                Map.of("light", new GuardedModelGateway(new StubRaw("light", false), gate, event -> { })),
                Map.of(), "", "", "light", "light");
        ModelMessage user = ModelMessage.withBlocks("user", "看图", List.of(
                ModelContentBlock.imageUrl("data:image/png;base64,AAAA")));
        assertThat(ROUTER.candidates(List.of(user), textOnly, ModelRouter.RoutingContext.defaultContext()))
                .isEmpty();
    }

    private record StubRaw(String id, boolean multimodal) implements RawModelGateway {
        @Override
        public ModelResponse chat(List<ModelMessage> messages, ModelOptions options) {
            return ModelResponse.ok("ok", 1, 1, id);
        }

        @Override
        public String provider() {
            return id;
        }

        @Override
        public boolean supportsMultimodal() {
            return multimodal;
        }
    }
}

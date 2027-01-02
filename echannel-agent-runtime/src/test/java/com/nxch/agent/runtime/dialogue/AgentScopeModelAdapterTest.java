package com.nxch.agent.runtime.dialogue;

import com.nxch.agent.core.model.ModelMessage;
import com.nxch.agent.core.model.ModelOptions;
import com.nxch.agent.core.model.ModelResponse;
import io.agentscope.core.message.ContentBlock;
import io.agentscope.core.message.Msg;
import io.agentscope.core.message.MsgRole;
import io.agentscope.core.message.TextBlock;
import io.agentscope.core.message.ToolUseBlock;
import io.agentscope.core.model.ChatResponse;
import io.agentscope.core.model.ToolSchema;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class AgentScopeModelAdapterTest {

    @Test
    void plainTextBecomesTextBlock() {
        List<List<ModelMessage>> captured = new ArrayList<>();
        AgentScopeModelAdapter adapter = new AgentScopeModelAdapter((messages, options) -> {
            captured.add(messages);
            return ModelResponse.ok("我是能力底座演示助手，可以帮你查询需求。", 12, 18, "mock");
        }, "mock");

        ChatResponse response = adapter.toChatResponse(ModelResponse.ok("我是能力底座演示助手。", 12, 18, "mock"));

        assertThat(response.getContent()).hasSize(1);
        assertThat(response.getContent().get(0)).isInstanceOf(TextBlock.class);
        assertThat(((TextBlock) response.getContent().get(0)).getText()).contains("能力底座演示助手");
        assertThat(response.getFinishReason()).isEqualTo("stop");
        assertThat(response.getUsage().getInputTokens()).isEqualTo(12);
    }

    @Test
    void toolJsonBecomesToolUseBlock() {
        AgentScopeModelAdapter adapter = new AgentScopeModelAdapter((m, o) -> ModelResponse.ok("x", 0, 0, "mock"), "mock");

        ChatResponse response = adapter.toChatResponse(ModelResponse.ok(
                "{\"tool\":\"rdmp_requirement_query\",\"arguments\":{\"status\":\"DRAFT\"},\"reason\":\"用户要查草稿\"}",
                5, 9, "mock"));

        ContentBlock block = response.getContent().get(0);
        assertThat(block).isInstanceOf(ToolUseBlock.class);
        ToolUseBlock toolUse = (ToolUseBlock) block;
        assertThat(toolUse.getName()).isEqualTo("rdmp_requirement_query");
        assertThat(toolUse.getInput()).containsEntry("status", "DRAFT");
        assertThat(response.getFinishReason()).isEqualTo("tool_calls");
    }

    @Test
    void seedToolCallTagBecomesToolUseBlockWithoutLeakingTag() {
        AgentScopeModelAdapter adapter = new AgentScopeModelAdapter((m, o) -> ModelResponse.ok("x", 0, 0, "newland"), "newland");

        ChatResponse response = adapter.toChatResponse(ModelResponse.ok(
                "<seed:tool_call><function name=\"rdmp_requirement_create\">"
                        + "<parameter name=\"title\" string=\"true\">登录失败重试</parameter>"
                        + "<parameter name=\"description\" string=\"true\">排查 &amp; 修复</parameter>"
                        + "</function></seed:tool_call>",
                5, 9, "newland-coding"));

        assertThat(response.getContent().get(0)).isInstanceOf(ToolUseBlock.class);
        ToolUseBlock toolUse = (ToolUseBlock) response.getContent().get(0);
        assertThat(toolUse.getName()).isEqualTo("rdmp_requirement_create");
        assertThat(toolUse.getInput()).containsEntry("title", "登录失败重试")
                .containsEntry("description", "排查 & 修复");
        assertThat(response.getFinishReason()).isEqualTo("tool_calls");
        assertThat(response.getContent().toString()).doesNotContain("seed:tool_call");
    }

    @Test
    void answerFieldIsPreferredOverRawJson() {
        AgentScopeModelAdapter adapter = new AgentScopeModelAdapter((m, o) -> ModelResponse.ok("x", 0, 0, "mock"), "mock");

        ChatResponse response = adapter.toChatResponse(ModelResponse.ok(
                "{\"tool\":null,\"answer\":\"可以帮你做三类事。\"}", 3, 4, "mock"));

        assertThat(((TextBlock) response.getContent().get(0)).getText()).isEqualTo("可以帮你做三类事。");
    }

    @Test
    void toolSchemasGoIntoTheSystemPrompt() {        AgentScopeModelAdapter adapter = new AgentScopeModelAdapter((m, o) -> ModelResponse.ok("x", 0, 0, "mock"), "mock");
        List<Msg> messages = List.of(Msg.builderForRole(MsgRole.USER)
                .textContent("帮我建一条需求")
                .build());
        ToolSchema schema = ToolSchema.builder()
                .name("rdmp_requirement_create")
                .description("新建需求")
                .parameters(Map.of("type", "object"))
                .build();

        List<ModelMessage> converted = adapter.toModelMessages(messages, List.of(schema));

        assertThat(converted).hasSize(2);
        assertThat(converted.get(0).role()).isEqualTo("system");
        assertThat(converted.get(0).content()).contains("rdmp_requirement_create").contains("\"tool\"");
        assertThat(converted.get(1).role()).isEqualTo("user");
        assertThat(converted.get(1).content()).isEqualTo("帮我建一条需求");
    }

    @Test
    void configuredMaxTokensGoToTheModelChannel() {
        List<ModelOptions> captured = new ArrayList<>();
        AgentScopeModelAdapter adapter = new AgentScopeModelAdapter((messages, options) -> {
            captured.add(options);
            return ModelResponse.ok("ok", 1, 1, "mock");
        }, "mock", 4096);

        adapter.doStream(List.of(Msg.builderForRole(MsgRole.USER).textContent("hi").build()),
                List.of(), null).blockFirst();

        assertThat(captured).hasSize(1);
        assertThat(captured.get(0).maxTokens()).isEqualTo(4096);
    }

    @Test
    void defaultAdapterKeepsLegacyLimit() {
        List<ModelOptions> captured = new ArrayList<>();
        AgentScopeModelAdapter adapter = new AgentScopeModelAdapter((messages, options) -> {
            captured.add(options);
            return ModelResponse.ok("ok", 1, 1, "mock");
        }, "mock");

        adapter.doStream(List.of(Msg.builderForRole(MsgRole.USER).textContent("hi").build()),
                List.of(), null).blockFirst();

        assertThat(captured.get(0).maxTokens()).isEqualTo(1024);
    }

    @Test
    void emptyContentIsMarkedWithEmptyFinishReason() {
        AgentScopeModelAdapter adapter = new AgentScopeModelAdapter(
                (m, o) -> ModelResponse.ok("", 0, 0, "mock"), "mock");

        ChatResponse response = adapter.toChatResponse(ModelResponse.ok("   ", 0, 0, "mock"));

        assertThat(response.getFinishReason()).isEqualTo("empty");
        assertThat(response.getContent()).hasSize(1);
    }

    @Test
    void imageBlockBecomesImageUrlContentBlock() {
        AgentScopeModelAdapter adapter = new AgentScopeModelAdapter(
                (m, o) -> ModelResponse.ok("x", 0, 0, "mock"), "mock");
        Msg user = Msg.builderForRole(MsgRole.USER)
                .content(List.of(
                        TextBlock.builder().text("图里是什么").build(),
                        io.agentscope.core.message.ImageBlock.builder()
                                .source(io.agentscope.core.message.Base64Source.builder()
                                        .mediaType("image/png")
                                        .data("AAAA")
                                        .build())
                                .build()))
                .build();

        List<ModelMessage> converted = adapter.toModelMessages(List.of(user), List.of());

        assertThat(converted).hasSize(1);
        ModelMessage message = converted.get(0);
        assertThat(message.content()).isEqualTo("图里是什么");
        assertThat(message.contentBlocks()).hasSize(2);
        assertThat(message.contentBlocks().get(0).isText()).isTrue();
        assertThat(message.contentBlocks().get(1).type()).isEqualTo("image_url");
        assertThat(message.contentBlocks().get(1).value()).isEqualTo("data:image/png;base64,AAAA");
    }

    @Test
    void plainTextMessageKeepsEmptyContentBlocks() {
        AgentScopeModelAdapter adapter = new AgentScopeModelAdapter(
                (m, o) -> ModelResponse.ok("x", 0, 0, "mock"), "mock");
        Msg user = Msg.builderForRole(MsgRole.USER).textContent("纯文本").build();

        List<ModelMessage> converted = adapter.toModelMessages(List.of(user), List.of());

        assertThat(converted.get(0).contentBlocks()).isEmpty();
        assertThat(converted.get(0).plainText()).isEqualTo("纯文本");
    }
}

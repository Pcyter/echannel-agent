package com.nxch.agent.runtime.profile;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;

class ProfileMemoryCommandParserTest {

    private final ProfileMemoryCommandParser parser = new ProfileMemoryCommandParser();

    @ParameterizedTest
    @CsvSource({
            "记住我的职业是企业级需求分析师, SAVE, occupation, 企业级需求分析师",
            "我的职业是需求分析师, SAVE, occupation, 需求分析师",
            "我是做Java开发的, SAVE, occupation, Java开发",
            "我是测试工程师, SAVE, occupation, 测试工程师",
            "我负责电渠需求交付, SAVE, role, 电渠需求交付",
            "记住我是前端工程师, SAVE, occupation, 前端工程师",
            "以后请叫我小明, SAVE, display_name, 小明",
            "我的称呼是小明, SAVE, display_name, 小明",
            "我的团队是电渠平台组, SAVE, team, 电渠平台组",
            "我的技术栈是Java、Spring、Redis, SAVE, tech_stack, Java、Spring、Redis",
            "我的工作背景是长期负责电子渠道需求交付, SAVE, work_context, 长期负责电子渠道需求交付"
    })
    void parsesExplicitSaveCommands(String input, String type, String field, String value) {
        ProfileMemoryCommandParser.Command command = parser.parse(input);
        assertThat(command.type().name()).isEqualTo(type);
        assertThat(command.field()).isEqualTo(ProfileField.fromCode(field).orElseThrow());
        assertThat(command.value()).isEqualTo(value);
        assertThat(command.pure()).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "你都记得我什么",
            "你记得我哪些背景",
            "我的长期记忆是什么",
            "你知道我什么背景"
    })
    void parsesQueries(String input) {
        assertThat(parser.parse(input).type()).isEqualTo(ProfileMemoryCommandParser.Type.QUERY);
        assertThat(parser.parse(input).pure()).isTrue();
    }

    @ParameterizedTest
    @CsvSource({
            "忘记我的职业, occupation",
            "忘掉我的称呼, display_name",
            "删除我的技术栈, tech_stack",
            "别记住我的团队, team"
    })
    void parsesFieldDeletion(String input, String field) {
        ProfileMemoryCommandParser.Command command = parser.parse(input);
        assertThat(command.type()).isEqualTo(ProfileMemoryCommandParser.Type.DELETE);
        assertThat(command.field()).isEqualTo(ProfileField.fromCode(field).orElseThrow());
        assertThat(command.pure()).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "忘掉关于我的全部长期记忆",
            "忘记我的全部长期记忆",
            "清空我的所有记忆",
            "删除全部记忆"
    })
    void parsesClearAll(String input) {
        ProfileMemoryCommandParser.Command command = parser.parse(input);
        assertThat(command.type()).isEqualTo(ProfileMemoryCommandParser.Type.CLEAR);
        assertThat(command.pure()).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "我是说这个需求怎么创建",
            "我是来查需求的",
            "我是来咨询审批流程的",
            "帮我查一下我是哪个团队的需求负责人",
            "这个需求我是说标题要改一下"
    })
    void doesNotMisclassifyOrdinaryBusinessSentences(String input) {
        assertThat(parser.parse(input).type()).isEqualTo(ProfileMemoryCommandParser.Type.NONE);
    }

    @org.junit.jupiter.api.Test
    void mixedBusinessSentenceKeepsOriginalInputAndIsNotPure() {
        String input = "我是需求分析师，帮我查一下最近的需求";
        ProfileMemoryCommandParser.Command command = parser.parse(input);
        assertThat(command.type()).isEqualTo(ProfileMemoryCommandParser.Type.SAVE);
        assertThat(command.field()).isEqualTo(ProfileField.OCCUPATION);
        assertThat(command.value()).isEqualTo("需求分析师");
        assertThat(command.pure()).isFalse();
        // 解析器不返回截断后的输入：运行时仍使用原始 input
        assertThat(input).contains("帮我查一下最近的需求");
    }

    @org.junit.jupiter.api.Test
    void mixedQueryDeleteAndClearRemainNonPureSoBusinessIntentContinues() {
        ProfileMemoryCommandParser.Command query = parser.parse("你都记得我什么，顺便帮我查需求");
        assertThat(query.type()).isEqualTo(ProfileMemoryCommandParser.Type.QUERY);
        assertThat(query.pure()).isFalse();

        ProfileMemoryCommandParser.Command delete = parser.parse("忘记我的职业，然后继续查这个需求");
        assertThat(delete.type()).isEqualTo(ProfileMemoryCommandParser.Type.DELETE);
        assertThat(delete.pure()).isFalse();

        ProfileMemoryCommandParser.Command clear = parser.parse("清空全部记忆，然后帮我查需求");
        assertThat(clear.type()).isEqualTo(ProfileMemoryCommandParser.Type.CLEAR);
        assertThat(clear.pure()).isFalse();
    }

    @org.junit.jupiter.api.Test
    void deleteWithoutRecognizedFieldNeedsClarificationInsteadOfClearing() {
        ProfileMemoryCommandParser.Command command = parser.parse("忘掉关于我的某件事");
        assertThat(command.type()).isEqualTo(ProfileMemoryCommandParser.Type.DELETE);
        assertThat(command.field()).isNull();
    }
}

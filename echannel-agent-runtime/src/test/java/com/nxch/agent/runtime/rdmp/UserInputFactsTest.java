package com.nxch.agent.runtime.rdmp;

import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class UserInputFactsTest {

    @Test
    void titleKeepsCommaAndStopsBeforeNextFieldLabel() {
        Map<String, String> facts = new UserInputFacts().extract(
                "需求标题：引进OCR签证识别，实现线上预售功能，描述你来写");

        assertThat(facts.get("title")).isEqualTo("引进OCR签证识别，实现线上预售功能");
        assertThat(facts).doesNotContainKey("description");
    }

    @Test
    void titleWithFollowingPriorityFieldIsSplitCorrectly() {
        Map<String, String> facts = new UserInputFacts().extract(
                "标题：登录失败重试，优先级 P1");

        assertThat(facts.get("title")).isEqualTo("登录失败重试");
        assertThat(facts.get("priority")).isEqualTo("P1");
    }

    @Test
    void explicitDescriptionIsExtractedButDelegatedDescriptionIsIgnored() {
        UserInputFacts facts = new UserInputFacts();

        assertThat(facts.extract("标题：线上预售，描述：支持预售订单在线提交")
                .get("description")).isEqualTo("支持预售订单在线提交");
        assertThat(facts.extract("标题：线上预售，描述你来写"))
                .doesNotContainKey("description");
    }

    @Test
    void colloquialCreatePhrasesAreRecognisedAsCreateIntent() {
        assertThat(UserInputFacts.detectIntent("帮我建一条需求")).isEqualTo(DialogueIntent.CREATE);
        assertThat(UserInputFacts.detectIntent("建个需求")).isEqualTo(DialogueIntent.CREATE);
        assertThat(UserInputFacts.detectIntent("需求标题：引进OCR签证识别，实现线上预售功能，描述你来写"))
                .isEqualTo(DialogueIntent.ANSWER);
    }
}

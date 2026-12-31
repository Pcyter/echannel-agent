package com.nxch.agent.runtime.dialogue;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** 模型协议流式解析：JSON answer 增量、转义跨分片、工具轮无增量与 seed 标签保护。 */
class ProtocolStreamExtractorTest {

    private static List<String> extract(String... chunks) {
        List<String> pieces = new ArrayList<>();
        ProtocolStreamExtractor extractor = new ProtocolStreamExtractor(pieces::add);
        for (String chunk : chunks) {
            extractor.feed(chunk);
        }
        extractor.finish();
        return pieces;
    }

    @Test
    void streamsAnswerValueAcrossChunksIncludingEscapesAndUnicode() {
        // {"tool":null,"answer":"你好\n\"世界\" \\ \u4f60"} 被拆成任意分片
        String json = "{\"tool\":null,\"answer\":\"你好\\n\\\"世界\\\" \\\\ \\u4f60\"}";
        List<String> pieces = extract(json.substring(0, 7), json.substring(7, 21),
                json.substring(21, 24), json.substring(24, 31), json.substring(31));

        assertThat(String.join("", pieces)).isEqualTo("你好\n\"世界\" \\ 你");
        assertThat(pieces.size()).isGreaterThan(1);
    }

    @Test
    void toolCallJsonProducesNoAnswerDeltas() {
        List<String> pieces = extract("{\"tool\":\"rdmp_requirement_",
                "query\",\"arguments\":{\"size\":20}}");

        assertThat(pieces).isEmpty();
    }

    @Test
    void plainTextStreamsButHidesSeedToolTag() {
        List<String> pieces = extract("好的，我帮你", "查一下 <seed:tool_", "call><function name=\"x\"></function></seed:tool_call>");

        assertThat(String.join("", pieces)).isEqualTo("好的，我帮你查一下 ");
        assertThat(String.join("", pieces)).doesNotContain("<seed");
    }

    @Test
    void seedXmlStartingContentProducesNoDeltas() {
        List<String> pieces = extract("<seed:tool_call><function name=\"x\">", "</function></seed:tool_call>");

        assertThat(pieces).isEmpty();
    }
}

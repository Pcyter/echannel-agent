package com.nxch.agent.runtime.a2a;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 结构化分析产物解析：小标题分节、条数上限与内部细节过滤。
 */
class RequirementAnalysisParserTest {

    @Test
    @DisplayName("按小标题拆出摘要、风险点与建议")
    void parsesSections() {
        RequirementAnalysisParser.Parsed parsed = RequirementAnalysisParser.parse(
                "摘要：建议补充对账周期\n"
                        + "风险点：口径不齐\n- 对账周期未定义\n"
                        + "建议：明确字段口径；补充灰度方案\n");

        assertThat(parsed.summary()).isEqualTo("建议补充对账周期");
        assertThat(parsed.risks()).containsExactly("口径不齐", "对账周期未定义");
        assertThat(parsed.suggestions()).containsExactly("明确字段口径", "补充灰度方案");
    }

    @Test
    @DisplayName("全角冒号与编号列表同样可识别")
    void parsesFullWidthColonAndNumberedList() {
        RequirementAnalysisParser.Parsed parsed = RequirementAnalysisParser.parse(
                "**摘要**：需要复核资费口径\n风险点：\n1. 资费版本不一致\n2、超出后资费缺失\n建议：\n1) 补版本比对\n");

        assertThat(parsed.summary()).isEqualTo("需要复核资费口径");
        assertThat(parsed.risks()).containsExactly("资费版本不一致", "超出后资费缺失");
        assertThat(parsed.suggestions()).containsExactly("补版本比对");
    }

    @Test
    @DisplayName("Markdown 二级标题与列表可解析成结构化产物")
    void parsesMarkdownHeadings() {
        RequirementAnalysisParser.Parsed parsed = RequirementAnalysisParser.parse(
                "## 摘要\n置信度低；未查到需求 REQ-20261229-0002\n"
                        + "## 风险点\n- 无法校验实际状态\n- 版本 2 无变更内容\n"
                        + "## 建议\n- 按需求编号精确查询\n");

        assertThat(parsed.summary()).contains("置信度低").contains("REQ-20261229-0002");
        assertThat(parsed.risks()).containsExactly("无法校验实际状态", "版本 2 无变更内容");
        assertThat(parsed.suggestions()).containsExactly("按需求编号精确查询");
    }

    @Test
    @DisplayName("结构不可识别时只给摘要，不猜风险点与建议")
    void plainTextBecomesSummaryOnly() {
        RequirementAnalysisParser.Parsed parsed =
                RequirementAnalysisParser.parse("这条需求影响面较大，建议先做灰度。");

        assertThat(parsed.summary()).isEqualTo("这条需求影响面较大，建议先做灰度。");
        assertThat(parsed.risks()).isEmpty();
        assertThat(parsed.suggestions()).isEmpty();
    }

    @Test
    @DisplayName("异常类名、内部地址与系统提示词不进入产物")
    void stripsInternalDetails() {
        RequirementAnalysisParser.Parsed parsed = RequirementAnalysisParser.parse(
                "摘要：java.lang.IllegalStateException: boom at http://10.0.0.1:8082 system prompt: secret\n");

        assertThat(parsed.summary()).doesNotContain("IllegalStateException")
                .doesNotContain("http://10.0.0.1")
                .doesNotContain("system prompt")
                .contains("本次分析未完成");
    }

    @Test
    @DisplayName("空输出给出兜底摘要，风险与建议条数受上限约束")
    void emptyOutputAndListCap() {
        RequirementAnalysisParser.Parsed empty = RequirementAnalysisParser.parse(" ");
        assertThat(empty.summary()).isEqualTo(RequirementAnalysisParser.EMPTY_SUMMARY);
        assertThat(empty.risks()).isEmpty();

        RequirementAnalysisParser.Parsed capped = RequirementAnalysisParser.parse(
                "风险点：一；二；三；四；五；六\n");
        assertThat(capped.risks()).hasSize(RequirementAnalysisParser.LIST_MAX);
    }
}

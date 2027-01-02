package com.nxch.agent.runtime.dialogue;

import com.nxch.agent.core.runtime.DialoguePersona;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class UserFacingTextTest {

    private static final List<String> INTERNAL_SAMPLES = List.of(
            "ToolNotAllowed / 授权",
            "ToolCallInvalid / 参数",
            "不在对话工具目录内",
            "RDMP code=1005 版本冲突",
            "RDMP code=1006 标题不能为空",
            "RDMP code=1007 终态不可编辑",
            "RDMP code=1008 非审批人",
            "RDMP code=1001 需求不存在",
            "RDMP code=1009 字典项被引用",
            "RDMP code=1010 字典编码重复",
            "RDMP code=1013 请先登录",
            "RDMP code=1015 请先修改初始密码",
            "RDMP code=1016 无权限访问该资源",
            "需求平台调用失败，未执行任何写操作。",
            "模型通道异常：connection refused",
            "出网内容被安全策略拦截：secret_key",
            "输出截断 / ModelOutputIncomplete",
            "空回答",
            "");

    @Test
    void everyInternalReasonMapsToReadableChineseWithoutInternalTerms() {
        for (String internal : INTERNAL_SAMPLES) {
            String text = UserFacingText.reason(internal, "tr-123");
            assertThat(text).as(internal).isNotBlank();
            assertThat(text).as(internal).contains("追踪号：tr-123");
            for (String forbidden : DialoguePersona.forbiddenTerms()) {
                assertThat(text).as(internal + " -> " + text)
                        .doesNotContain(forbidden, "rdmp_", "code=", "traceId=");
            }
        }
    }

    @Test
    void specificReasonsKeepTheirOwnGuidance() {
        assertThat(UserFacingText.reason("ToolNotAllowed / 授权", null)).contains("需要先授权", "未执行任何写入");
        assertThat(UserFacingText.reason("ToolCallInvalid / 参数", null)).contains("没能完全理解");
        assertThat(UserFacingText.reason("RDMP code=1008 非审批人", null)).contains("审批人");
        assertThat(UserFacingText.reason("RDMP upstream timeout", null)).contains("需求平台暂时不可用");
    }

    @Test
    void blankOrDashTraceIdIsNotAppended() {
        assertThat(UserFacingText.reason("ToolNotAllowed / 授权", null)).doesNotContain("追踪号");
        assertThat(UserFacingText.reason("ToolNotAllowed / 授权", "-")).doesNotContain("追踪号");
    }

    @Test
    void fieldAndActionLabelsAreUserFacing() {
        assertThat(UserFacingText.fieldLabel("title")).isEqualTo("需求标题");
        assertThat(UserFacingText.fieldLabel("unknown_field")).isEqualTo("unknown_field");
        assertThat(UserFacingText.actionName("rdmp_requirement_create")).isEqualTo("新增需求");
        assertThat(UserFacingText.actionName(null)).isEqualTo("本次操作");
        assertThat(UserFacingText.pending(List.of("title", "priority", "id", "keyword")))
                .isEqualTo("需求标题、优先级、需求编号");
    }

    @Test
    void reasonTableCoversEveryMappedInternalCode() {        Map<String, String> expected = Map.of(
                "1005", "刷新",
                "1006", "信息不完整",
                "1007", "已关闭",
                "1008", "审批人",
                "1001", "不存在",
                "1009", "引用",
                "1010", "编码");
        expected.forEach((code, phrase) ->
                assertThat(UserFacingText.reason("RDMP code=" + code, null)).as(code).contains(phrase));
    }

    @Test
    void truncationReasonsGiveActionableCopy() {
        String truncated = UserFacingText.reason("输出截断 / ModelOutputIncomplete", "tr-9");

        assertThat(truncated).contains("长度限制", "拆小", "没有改动任何数据", "追踪号：tr-9");
        assertThat(truncated).doesNotContain("Model", "Truncated", "max_tokens");
        assertThat(UserFacingText.category("输出截断 / ModelOutputIncomplete")).isEqualTo("回答被截断");
        assertThat(UserFacingText.category("空回答")).isEqualTo("回答被截断");
        assertThat(UserFacingText.reason("空回答", null)).contains("长度限制");
    }

    @Test
    void unmappedReasonStaysActionable() {
        String text = UserFacingText.reason("某个未登记的原因 xyz", "tr-7");

        assertThat(text).contains("暂未归类", "追踪号：tr-7").doesNotContain("换个说法", "xyz");
    }

    @Test
    void degradeHintsCarryResumeGuidance() {
        assertThat(UserFacingText.reason("模型通道异常：connection refused", null))
                .contains("「继续」");
        assertThat(UserFacingText.reason("RDMP upstream timeout", null)).contains("「继续」");
        assertThat(UserFacingText.reason("输出截断 / ModelOutputIncomplete", null)).contains("「继续」");
        assertThat(UserFacingText.reason("某个未登记的原因 xyz", null)).contains("「继续」");
        assertThat(UserFacingText.noPendingTurn()).contains("当前没有待继续的操作");
    }

    @Test
    void oversizedDenialIsNotReportedAsSecret() {
        // D5：超限拦截与 L2 密钥拦截必须给不同文案，超限不得误报「疑似密钥」
        String oversized = UserFacingText.reason("出网内容超限拦截：载荷超过上限: 40000 > 32768", null);
        assertThat(oversized).contains("超过单次上限", "精简或拆分").doesNotContain("疑似密钥");

        String sensitive = UserFacingText.reason("出网内容被安全策略拦截：PEM 私钥", null);
        assertThat(sensitive).contains("疑似密钥").doesNotContain("超过单次上限");

        assertThat(UserFacingText.category("出网内容超限拦截：载荷超过上限")).isEqualTo("内容超过上限");
        assertThat(UserFacingText.category("出网内容被安全策略拦截：PEM 私钥")).isEqualTo("内容被安全拦截");
    }

    @Test
    void authAndPermissionFailuresAreDistinctFromNotFound() {
        String auth = UserFacingText.reason("RDMP code=1013 请先登录 secret-token-abc traceId=tr-401", "tr-9");
        assertThat(auth)
                .contains("Agent 服务尚未获得需求平台访问授权", "服务凭证缺失或不一致", "联系管理员",
                        "重新登录控制台", "追踪号：tr-9", "未执行任何写入")
                .doesNotContain("需求不存在", "暂时查不到", "需求平台暂时不可用", "RDMP code=", "secret-token-abc");
        assertThat(UserFacingText.category("RDMP code=1013 请先登录")).isEqualTo("需求平台授权未就绪");

        String mustChange = UserFacingText.reason("RDMP code=1015 请先修改初始密码", null);
        assertThat(mustChange).contains("初始密码", "未执行任何写入")
                .doesNotContain("需求不存在", "暂时查不到", "需求平台暂时不可用");
        assertThat(UserFacingText.category("RDMP code=1015")).isEqualTo("需求平台需完成改密");

        String forbidden = UserFacingText.reason("RDMP code=1016 无权限访问该资源", null);
        assertThat(forbidden).contains("无权执行", "未执行任何写入")
                .doesNotContain("需求不存在", "暂时查不到", "需求平台暂时不可用");
        assertThat(UserFacingText.category("RDMP code=1016")).isEqualTo("需求平台无操作权限");
    }

    @Test
    void upstreamFailureIsDistinguishableFromNotFound() {
        // D-07：上游不可达必须命中「需求平台不可用」，不得与「不存在」混淆
        String unreachable = UserFacingText.reason("需求平台暂时不可用（rdmp_requirement_approve）：I/O error", null);
        assertThat(unreachable).contains("需求平台暂时不可用").doesNotContain("不存在");
    }

    @Test
    void rejectRemarkLabelDiffersFromApprove() {
        assertThat(UserFacingText.fieldLabel("remark")).isEqualTo("审批意见");
        assertThat(UserFacingText.fieldLabel("rdmp_requirement_reject", "remark")).isEqualTo("驳回意见");
        assertThat(UserFacingText.fieldLabel("rdmp_requirement_approve", "remark")).isEqualTo("审批意见");
        assertThat(UserFacingText.fieldLabel("reqCode")).isEqualTo("需求编号");
        assertThat(UserFacingText.statusLabel("SCHEDULED")).isEqualTo("已排期");
        assertThat(UserFacingText.statusLabel("REJECTED")).isEqualTo("已驳回");
    }
}

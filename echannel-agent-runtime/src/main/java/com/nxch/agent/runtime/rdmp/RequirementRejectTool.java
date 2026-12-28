package com.nxch.agent.runtime.rdmp;

import com.nxch.agent.runtime.dto.RdmpDtos.RequirementDetail;
import com.nxch.agent.runtime.dto.RdmpDtos.RequirementView;
import com.nxch.agent.runtime.dto.RdmpDtos.TransitionRequest;
import com.nxch.agent.core.tool.AgentTool;
import com.nxch.agent.core.tool.Permission;
import com.nxch.agent.core.tool.ToolContext;
import com.nxch.agent.core.tool.ToolException;
import com.nxch.agent.core.tool.ToolResult;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 对话驳回需求工具：REVIEWING→REJECTED（action=reject），意见必填。
 * 意见缺失或仅空白字符时直接抛中文 ToolException，不发起上游调用。
 * version 缺省时经 U07 详情取回；写操作需 allowedTools 显式授权（独立授权项，与审批互不替代）。
 */
@Component
@ConditionalOnProperty(name = "agent.runtime.mode", havingValue = "embedded", matchIfMissing = true)
@RequiredArgsConstructor
public class RequirementRejectTool implements AgentTool<RequirementRejectTool.Input, ToolResult> {

    private final RdmpClient rdmpClient;

    public record Input(Long id, String code, String remark, Integer version) {
    }

    @Override
    public String name() {
        return RdmpClient.TOOL_REJECT;
    }

    @Override
    public String description() {
        return "驳回需求平台中处于评审中的需求，使其流转到已驳回。"
                + "必填参数：id 与 remark（驳回意见，必须写明驳回原因）。"
                + "仅在用户明确要求驳回/评审不通过时调用；"
                + "驳回意见为空时不要调用本工具，先向用户询问驳回原因；"
                + "用户要求审批通过时不要调用本工具。";
    }

    @Override
    public Class<Input> inputType() {
        return Input.class;
    }

    @Override
    public Permission permission() {
        return Permission.WRITE;
    }

    @Override
    public ToolResult invoke(Input input, ToolContext ctx) {
        if (input == null || input.id() == null) {
            throw new ToolException(name(), "id 必填");
        }
        if (input.remark() == null || input.remark().isBlank()) {
            throw new ToolException(name(), "驳回需求必须填写评审意见，请说明驳回原因");
        }
        long id = input.id();
        Integer version = input.version();
        String before = "UNKNOWN";
        if (version == null) {
            RequirementDetail detail = rdmpClient.detail(id);
            if (detail == null || detail.requirement() == null) {
                throw new ToolException(name(), "需求不存在: " + id);
            }
            version = detail.requirement().version();
            before = detail.requirement().status();
        }
        RequirementView view = rdmpClient.transition(id,
                new TransitionRequest("reject", input.remark().trim(), version), ctx.userId());

        Map<String, Object> data = new LinkedHashMap<>();
        data.put("id", view.id());
        data.put("reqCode", view.reqCode());
        data.put("status", view.status());
        data.put("version", view.version());
        data.put("before", before);
        data.put("remark", input.remark().trim());

        String summary = "已驳回需求 %s（id=%d，%s→%s，驳回意见：%s）"
                .formatted(view.reqCode(), view.id(), before, view.status(), input.remark().trim());
        boolean truncated = summary.getBytes(StandardCharsets.UTF_8).length > maxResultBytes();
        return new ToolResult(data, truncated, summary);
    }
}

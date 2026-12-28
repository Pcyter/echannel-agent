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
 * 对话审批需求工具：REVIEWING→SCHEDULED（action=approve）。
 * version 缺省时经 U07 详情取回；写操作需 allowedTools 显式授权。
 */
@Component
@ConditionalOnProperty(name = "agent.runtime.mode", havingValue = "embedded", matchIfMissing = true)
@RequiredArgsConstructor
public class RequirementApproveTool implements AgentTool<RequirementApproveTool.Input, ToolResult> {

    private final RdmpClient rdmpClient;

    public record Input(Long id, String remark, Integer version) {
    }

    @Override
    public String name() {
        return RdmpClient.TOOL_APPROVE;
    }

    @Override
    public String description() {
        return "审批通过需求平台中处于评审中的需求，使其从评审流转到已排期。"
                + "必填参数：id（需求平台内的数字标识）。"
                + "仅在用户明确要求审批通过/同意执行时调用；"
                + "用户要求驳回或评审不通过时不要调用本工具，应改用驳回需求的能力并填写驳回原因。";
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
        long id = input.id();
        Integer version = input.version();
        String before = "UNKNOWN";
        if (version == null) {
            //TODO 调用client 实现
            RequirementDetail detail = rdmpClient.detail(id);
            if (detail == null || detail.requirement() == null) {
                throw new ToolException(name(), "需求不存在: " + id);
            }
            version = detail.requirement().version();
            before = detail.requirement().status();
        }
        RequirementView view = rdmpClient.transition(id, new TransitionRequest("approve", input.remark(), version),
                ctx.userId());

        Map<String, Object> data = new LinkedHashMap<>();
        data.put("id", view.id());
        data.put("reqCode", view.reqCode());
        data.put("status", view.status());
        data.put("version", view.version());
        data.put("before", before);

        String summary = "已审批需求 %s（id=%d，%s→%s，version=%d→%d）"
                .formatted(view.reqCode(), view.id(), before, view.status(), version, view.version());
        boolean truncated = summary.getBytes(StandardCharsets.UTF_8).length > maxResultBytes();
        return new ToolResult(data, truncated, summary);
    }
}

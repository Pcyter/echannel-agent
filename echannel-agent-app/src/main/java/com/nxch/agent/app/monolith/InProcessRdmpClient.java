package com.nxch.agent.app.monolith;

import com.mybatisflex.core.paginate.Page;
import com.nxch.agent.common.api.PageResult;
import com.nxch.agent.common.trace.TraceContext;
import com.nxch.agent.core.tool.ToolException;
import com.nxch.agent.rdmp.entity.ReqRequirement;
import com.nxch.agent.rdmp.entity.SysDictItem;
import com.nxch.agent.rdmp.dto.RequirementDtos;
import com.nxch.agent.rdmp.service.BizException;
import com.nxch.agent.rdmp.service.RequirementService;
import com.nxch.agent.rdmp.service.ViewMapper;
import com.nxch.agent.runtime.dto.RdmpDtos.CreateRequirementRequest;
import com.nxch.agent.runtime.dto.RdmpDtos.LabelColor;
import com.nxch.agent.runtime.dto.RdmpDtos.RequirementDetail;
import com.nxch.agent.runtime.dto.RdmpDtos.RequirementView;
import com.nxch.agent.runtime.dto.RdmpDtos.TransitionRequest;
import com.nxch.agent.runtime.rdmp.RdmpClient;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validator;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Set;
import java.util.function.Supplier;

/**
 * 模块化单体的需求平台进程内实现：直接调用需求平台服务层，
 * 保留 controller @Valid 校验、业务错误码、操作人与链路口径，不经过独立 8084 端口。
 */
@Component
@ConditionalOnProperty(name = "agent.monolith.inprocess", havingValue = "true")
@Slf4j
@RequiredArgsConstructor
public class InProcessRdmpClient implements RdmpClient {

    private final RequirementService requirementService;
    private final Validator validator;

    @Override
    public RequirementView create(CreateRequirementRequest body, String userId) {
        String tool = RdmpClient.TOOL_CREATE;
        validateCreate(body);
        return call(tool, userId, () -> {
            ReqRequirement r = requirementService.create(body.title(), body.description(),
                    body.type(), body.priority(), body.owner(), body.reviewer(), body.expectDate());
            return view(r);
        });
    }

    @Override
    public RequirementView transition(long id, TransitionRequest body, String userId) {
        String tool = "reject".equals(body == null ? null : body.action()) ? RdmpClient.TOOL_REJECT : RdmpClient.TOOL_APPROVE;
        validateTransition(body);
        return call(tool, userId, () -> {
            ReqRequirement r = requirementService.transition(id,
                    body == null ? null : body.action(), body == null ? null : body.remark(),
                    body == null ? null : body.version());
            return view(r);
        });
    }

    @Override
    public RequirementDetail detail(long id) {
        return call(RdmpClient.TOOL_APPROVE, "agent-reader", () -> {
            ReqRequirement r = requirementService.get(id);
            return new RequirementDetail(view(r),
                    label("REQ_TYPE", r.getType()),
                    label("REQ_PRIORITY", r.getPriority()),
                    label("REQ_STATUS_LABEL", r.getStatus()));
        });
    }

    @Override
    public PageResult<RequirementView> page(String status, String priority, String type,
                                            String keyword, int page, int size) {
        return page(status, priority, type, keyword, null, page, size);
    }

    @Override
    public PageResult<RequirementView> page(String status, String priority, String type,
                                            String keyword, String reqCode, int page, int size) {
        return call(RdmpClient.TOOL_QUERY, "agent-reader", () -> {
            Page<ReqRequirement> p = requirementService.page(status, priority, type, keyword, reqCode, page, size);
            List<RequirementView> records = p.getRecords().stream().map(InProcessRdmpClient::view).toList();
            return new PageResult<>(p.getTotalRow(), (int) p.getPageNumber(), (int) p.getPageSize(), records);
        });
    }

    private <T> T call(String tool, String userId, Supplier<T> action) {
        String trace = TraceContext.traceIdOr("-");
        String task = TraceContext.taskId().orElse(null);
        String operator = userId == null || userId.isBlank() ? "anonymous" : userId;
        try {
            return InProcessContext.call(operator, trace, task, () -> {
                try {
                    return action.get();
                } catch (BizException e) {
                    throw new ToolException(tool, "RDMP code=" + e.getCode() + " " + e.getMessage()
                            + " traceId=" + trace);
                }
            });
        } catch (ToolException e) {
            throw e;
        } catch (RuntimeException e) {
            log.warn("rdmp.inprocess 调用失败 tool={} userId={} traceId={}", tool, operator, trace, e);
            throw new ToolException(tool, "RDMP code=500 服务暂时不可用，请稍后重试。 traceId=" + trace, e);
        }
    }

    private void validateCreate(CreateRequirementRequest body) {
        if (body == null) {
            throw new ToolException(RdmpClient.TOOL_CREATE, invalidMessage("请求体不能为空"));
        }
        var dto = new RequirementDtos.CreateRequirementRequest(
                body.title(), body.description(), body.type(), body.priority(),
                body.owner(), body.reviewer(), body.expectDate());
        validate(dto, RdmpClient.TOOL_CREATE);
    }

    private void validateTransition(TransitionRequest body) {
        if (body == null) {
            throw new ToolException(RdmpClient.TOOL_APPROVE, invalidMessage("请求体不能为空"));
        }
        var dto = new RequirementDtos.TransitionRequest(
                body.action(), body.remark(), body.version());
        validate(dto, "reject".equals(body.action()) ? RdmpClient.TOOL_REJECT : RdmpClient.TOOL_APPROVE);
    }

    private <T> void validate(T dto, String tool) {
        Set<ConstraintViolation<T>> violations = validator.validate(dto);
        if (violations.isEmpty()) {
            return;
        }
        String message = violations.stream()
                .map(v -> v.getPropertyPath() + ": " + v.getMessage())
                .sorted()
                .reduce((a, b) -> a + "; " + b)
                .orElse("参数校验失败");
        throw new ToolException(tool, invalidMessage(message));
    }

    private static String invalidMessage(String message) {
        return "RDMP code=1006 " + message + " traceId=" + TraceContext.traceIdOr("-");
    }

    private LabelColor label(String dictType, String code) {
        if (code == null) {
            return null;
        }
        SysDictItem item = requirementService.dictMap(dictType).get(code);
        if (item == null) {
            return new LabelColor(code, code, null);
        }
        return new LabelColor(code, item.getItemLabel(), item.getColor());
    }

    private static RequirementView view(ReqRequirement r) {
        var v = ViewMapper.requirement(r);
        return new RequirementView(v.id(), v.reqCode(), v.title(), v.description(),
                v.type(), v.priority(), v.status(), v.owner(), v.reporter(), v.reviewer(),
                v.expectDate(), v.acceptDate(), v.version(), v.createdBy(), v.updatedBy(),
                v.createdAt(), v.updatedAt());
    }
}

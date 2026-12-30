package com.nxch.agent.app.monolith;

import com.mybatisflex.core.paginate.Page;
import com.nxch.agent.common.trace.TraceContext;
import com.nxch.agent.graph.config.RequirementWorkflowToolsProperties;
import com.nxch.agent.graph.workflow.RdmpRequirementWorkflowTools;
import com.nxch.agent.graph.workflow.RdmpRequirementWorkflowTools.RdmpBusinessException;
import com.nxch.agent.graph.workflow.RequirementWorkflowTools;
import com.nxch.agent.rdmp.dto.RequirementDtos;
import com.nxch.agent.rdmp.entity.ReqRequirement;
import com.nxch.agent.rdmp.service.BizException;
import com.nxch.agent.rdmp.service.CommentService;
import com.nxch.agent.rdmp.service.RequirementService;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validator;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Set;
import java.util.function.Supplier;

/**
 * 模块化单体的需求工作流工具实现：进程内调用需求平台服务层，
 * 保持既有需求预检/流转、新建落库与审批意见写入、after-persist 交回评审、
 * 版本乐观锁与审批人软约束等 HTTP 实现的语义。
 */
@Component
@ConditionalOnExpression("'${agent.monolith.inprocess:true}' == 'true' && '${agent.workflow-tools.mode:}' == 'inprocess'")
@Slf4j
@RequiredArgsConstructor
public class InProcessRequirementWorkflowTools implements RequirementWorkflowTools {

    private final RequirementService requirementService;
    private final CommentService commentService;
    private final RequirementWorkflowToolsProperties properties;
    private final Validator validator;

    @Override
    public List<String> findSimilarRequirements(String title) {
        String keyword = title == null ? "" : title.trim();
        try {
            return InProcessContext.call(properties.defaultUserId(), traceId(null), TraceContext.taskId().orElse(null),
                    () -> {
                        Page<ReqRequirement> p = requirementService.page(null, null, null, keyword,
                                null, 1, 5);
                        return p.getRecords().stream()
                                .map(ReqRequirement::getTitle)
                                .filter(v -> v != null && !v.isBlank())
                                .toList();
                    });
        } catch (RuntimeException e) {
            log.warn("rdmp.inprocess findSimilarRequirements 失败 title={}", title, e);
            return List.of();
        }
    }

    @Override
    public ExistingRequirement precheckExisting(PrecheckCommand command) {
        String userId = userId(command == null ? null : command.userId());
        String trace = traceId(command == null ? null : command.traceId());
        return call(trace, userId, () -> {
            try {
                return lookUp(command == null ? null : command.requirementId(),
                        command == null ? null : command.reqCode());
            } catch (BizException e) {
                return null;
            }
        });
    }

    @Override
    public TransitionResult transitionExisting(TransitionCommand command) {
        if (command == null || command.requirementId() == null || command.requirementId().isBlank()) {
            throw new IllegalStateException("既有需求流转缺少需求标识");
        }
        long id = parseRequirementId(command.requirementId());
        validateTransition(command);
        String userId = userId(command.userId());
        String trace = traceId(command.traceId());
        return call(trace, userId, () -> {
            ReqRequirement r = requirementService.transition(id, command.action(), command.opinion(),
                    command.expectedVersion());
            log.info("rdmp.transition workflowId={} reqCode={} action={} status={} version={}",
                    command.workflowId(), r.getReqCode(), command.action(), r.getStatus(), r.getVersion());
            return new TransitionResult(String.valueOf(r.getId()), r.getReqCode(), r.getStatus(), r.getVersion());
        });
    }

    @Override
    public PersistedRequirement persistRequirement(PersistCommand command) {
        validatePersist(command);
        String userId = userId(command.userId());
        String trace = traceId(command.traceId());
        return call(trace, userId, () -> {
            ReqRequirement r = requirementService.create(command.title(), command.description(),
                    null, command.priority(), null, command.reviewer(), null);
            long id = r.getId();
            String reqCode = r.getReqCode();
            int version = r.getVersion();
            if (command.approvalOpinion() != null && !command.approvalOpinion().isBlank()) {
                commentService.create(id, command.approvalOpinion());
            }
            log.info("rdmp.persist workflowId={} reqCode={} id={}", command.workflowId(), reqCode, id);
            if (RdmpRequirementWorkflowTools.AFTER_PERSIST_SUBMIT_REVIEW.equals(properties.afterPersist())) {
                submitReview(id, reqCode, version, command);
            }
            return new PersistedRequirement(reqCode);
        });
    }

    private void submitReview(long id, String reqCode, int version, PersistCommand command) {
        try {
            ReqRequirement r = requirementService.transition(id, "submit_review",
                    "流程审批通过，转入需求评审", version);
            log.info("rdmp.persist.submit-review workflowId={} reqCode={} status={} version={}",
                    command.workflowId(), reqCode, r.getStatus(), r.getVersion());
        } catch (RuntimeException e) {
            throw new IllegalStateException("需求已创建 " + reqCode + "，但未能进入评审：" + e.getMessage(), e);
        }
    }

    private ExistingRequirement lookUp(String requirementId, String reqCode) {
        if (requirementId != null && !requirementId.isBlank() && isNumeric(requirementId)) {
            try {
                ReqRequirement direct = requirementService.get(Long.parseLong(requirementId));
                if (direct != null) {
                    return new ExistingRequirement(String.valueOf(direct.getId()), direct.getReqCode(),
                            direct.getStatus(), direct.getVersion());
                }
            } catch (BizException e) {
                // 1001 不存在：继续用编号兜底
            }
        }
        String code = reqCode;
        if ((code == null || code.isBlank()) && requirementId != null && !requirementId.isBlank()) {
            code = requirementId;
        }
        if (code == null || code.isBlank()) {
            return null;
        }
        Page<ReqRequirement> p = requirementService.page(null, null, null, null, code, 1, 5);
        if (p == null || p.getRecords() == null) {
            return null;
        }
        for (ReqRequirement r : p.getRecords()) {
            if (code.equalsIgnoreCase(r.getReqCode())) {
                return new ExistingRequirement(String.valueOf(r.getId()), r.getReqCode(),
                        r.getStatus(), r.getVersion());
            }
        }
        return null;
    }

    private <T> T call(String trace, String userId, Supplier<T> action) {
        try {
            return InProcessContext.call(userId, trace, TraceContext.taskId().orElse(null), () -> {
                try {
                    return action.get();
                } catch (BizException e) {
                    throw new RdmpBusinessException(e.getCode(), e.getMessage());
                }
            });
        } catch (RdmpBusinessException e) {
            throw e;
        } catch (IllegalStateException e) {
            throw e;
        } catch (RuntimeException e) {
            log.warn("rdmp.inprocess 工作流工具调用失败 traceId={}", trace, e);
            throw new IllegalStateException("需求平台暂不可达，请稍后重试", e);
        }
    }

    private void validatePersist(PersistCommand command) {
        var dto = new RequirementDtos.CreateRequirementRequest(
                command.title(), command.description(), null, command.priority(),
                null, command.reviewer(), null);
        Set<ConstraintViolation<RequirementDtos.CreateRequirementRequest>> violations =
                validator.validate(dto);
        if (!violations.isEmpty()) {
            throw new RdmpBusinessException(1006, joinViolations(violations));
        }
    }

    private void validateTransition(TransitionCommand command) {
        var dto = new RequirementDtos.TransitionRequest(
                command.action(), command.opinion(), command.expectedVersion());
        Set<ConstraintViolation<RequirementDtos.TransitionRequest>> violations =
                validator.validate(dto);
        if (!violations.isEmpty()) {
            throw new RdmpBusinessException(1006, joinViolations(violations));
        }
    }

    private static <T> String joinViolations(Set<ConstraintViolation<T>> violations) {
        return violations.stream()
                .map(v -> v.getPropertyPath() + ": " + v.getMessage())
                .sorted()
                .reduce((a, b) -> a + "; " + b)
                .orElse("参数校验失败");
    }

    private static long parseRequirementId(String raw) {
        if (!isNumeric(raw)) {
            throw new RdmpBusinessException(1006, "参数格式不正确：id 应为合法值");
        }
        try {
            return Long.parseLong(raw);
        } catch (NumberFormatException e) {
            throw new RdmpBusinessException(1006, "参数格式不正确：id 应为合法值");
        }
    }

    private String userId(String value) {
        return value == null || value.isBlank() ? properties.defaultUserId() : value;
    }

    private String traceId(String value) {
        if (value != null && !value.isBlank()) {
            return value;
        }
        return TraceContext.traceIdOr("-");
    }

    private static boolean isNumeric(String value) {
        if (value == null || value.isEmpty()) {
            return false;
        }
        for (char c : value.toCharArray()) {
            if (!Character.isDigit(c)) {
                return false;
            }
        }
        return true;
    }
}

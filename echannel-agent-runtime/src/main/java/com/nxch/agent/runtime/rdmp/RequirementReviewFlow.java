package com.nxch.agent.runtime.rdmp;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.nxch.agent.core.tool.AgentTool;
import com.nxch.agent.core.tool.ToolContext;
import com.nxch.agent.core.tool.ToolRegistry;
import com.nxch.agent.core.tool.ToolResult;
import com.nxch.agent.runtime.dto.RdmpDtos;
import lombok.RequiredArgsConstructor;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 审批/驳回显式编排（D4）：{@code resolve → precheck → execute → report}。
 *
 * <p>解析由 {@link RequirementReferenceResolver} 完成，目标以 {@link ResolvedReference} 传入；
 * 本类负责状态预检、版本冲突识别与一次流转调用，返回中立结果，由对话运行时统一组织文案。
 * 预检不通过或版本过期时绝不执行流转。</p>
 */
@RequiredArgsConstructor
public final class RequirementReviewFlow {

    public enum Status {
        EXECUTED,
        NOT_REVIEWING,
        VERSION_CONFLICT,
        MISSING_REMARK,
        TOOL_UNAVAILABLE,
        FAILED
    }

    /**
     * @param status  编排结果
     * @param target  最新目标（版本冲突时为重新取到的 version/status）
     * @param summary 成功时的工具摘要
     * @param data    成功时的工具结构化数据
     * @param error   失败原因（仅内部日志/分类使用，不直接展示）
     */
    public record Outcome(Status status, ResolvedReference target, String summary,
                          Map<String, Object> data, String error) {

        public boolean executed() {
            return status == Status.EXECUTED;
        }
    }

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final RdmpClient client;
    private final ToolRegistry registry;

    /** 只读刷新目标状态/版本；失败时返回 null，由调用方沿用旧值。 */
    public ResolvedReference refresh(ResolvedReference target) {
        if (target == null || target.id() == null || client == null) {
            return null;
        }
        try {
            RdmpDtos.RequirementDetail detail = client.detail(target.id());
            if (detail != null && detail.requirement() != null) {
                RdmpDtos.RequirementView v = detail.requirement();
                return new ResolvedReference(v.id(), v.reqCode(), v.status(), v.version(), "resolved");
            }
        } catch (RuntimeException ignored) {
            // 只读核对失败不阻断主流程
        }
        return null;
    }

    /**
     * 执行预检与流转。
     *
     * @param approve true=审批通过，false=驳回
     * @param target  已解析目标
     * @param remark  审批意见/驳回意见（驳回必填）
     */
    public Outcome execute(boolean approve, ResolvedReference target, String remark, ToolContext context) {
        if (target == null) {
            return new Outcome(Status.FAILED, null, null, Map.of(), "缺少目标需求");
        }
        if (!approve && (remark == null || remark.isBlank())) {
            return new Outcome(Status.MISSING_REMARK, target, null, Map.of(), "驳回意见为空");
        }
        if (target.status() != null && !"REVIEWING".equals(target.status())) {
            return new Outcome(Status.NOT_REVIEWING, target, null, Map.of(),
                    "状态不满足流转前提：" + target.status());
        }
        String toolName = approve ? RdmpClient.TOOL_APPROVE : RdmpClient.TOOL_REJECT;
        AgentTool<?, ?> tool = registry.find(toolName).orElse(null);
        if (tool == null) {
            return new Outcome(Status.TOOL_UNAVAILABLE, target, null, Map.of(), "工具不可用：" + toolName);
        }
        Map<String, Object> args = new LinkedHashMap<>();
        args.put("id", target.id());
        if (remark != null && !remark.isBlank()) {
            args.put("remark", remark);
        }
        if (target.version() != null) {
            args.put("version", target.version());
        }
        try {
            Object input = MAPPER.convertValue(args, tool.inputType());
            Object result = invoke(tool, input, context);
            String summary = result instanceof ToolResult tr && tr.summary() != null
                    ? tr.summary() : String.valueOf(result);
            Map<String, Object> data = Map.of();
            if (result instanceof ToolResult tr && tr.data() instanceof Map<?, ?> raw) {
                data = new LinkedHashMap<>();
                for (Map.Entry<?, ?> e : raw.entrySet()) {
                    data.put(String.valueOf(e.getKey()), e.getValue());
                }
            }
            return new Outcome(Status.EXECUTED, target, summary, data, null);
        } catch (RuntimeException e) {
            if (isVersionConflict(e)) {
                ResolvedReference fresh = refresh(target);
                return new Outcome(Status.VERSION_CONFLICT, fresh == null ? target : fresh,
                        null, Map.of(), rootMessage(e));
            }
            return new Outcome(Status.FAILED, target, null, Map.of(), rootMessage(e));
        }
    }

    /** 1005 = 版本过期/被他人更新；按上游错误文本识别。 */
    public static boolean isVersionConflict(Throwable e) {
        for (Throwable t = e; t != null; t = t.getCause()) {
            String m = t.getMessage();
            if (m != null && (m.contains("1005") || m.contains("版本") || m.contains("已被他人修改"))) {
                return true;
            }
        }
        return false;
    }

    private static String rootMessage(Throwable e) {
        Throwable t = e;
        while (t.getCause() != null && t.getCause() != t) {
            t = t.getCause();
        }
        return t.getMessage() == null ? t.getClass().getSimpleName() : t.getMessage();
    }

    @SuppressWarnings("unchecked")
    private static Object invoke(AgentTool<?, ?> tool, Object input, ToolContext context) {
        return ((AgentTool<Object, Object>) tool).invoke(input, context);
    }
}

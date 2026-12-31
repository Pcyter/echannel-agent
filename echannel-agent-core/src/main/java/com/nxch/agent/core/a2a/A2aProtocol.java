package com.nxch.agent.core.a2a;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * A2A 1.0 协议的最小共享契约（AgentCard / JSON-RPC 2.0 / Task）。
 *
 * <p>不依赖任何第三方 A2A SDK：AgentScope starter 的传递依赖在当前内网镜像不可解析，
 * 按 design.md D3 以标准 A2A 1.0 契约实现，确保 Graph 与问答运行时跨框架互调，
 * 待 `spring-ai-agent` 正式发布后仅替换实现层。</p>
 */
public final class A2aProtocol {

    public static final String PROTOCOL_VERSION = "1.0";
    public static final String JSONRPC_VERSION = "2.0";
    public static final String METHOD_SEND_MESSAGE = "SendMessage";
    public static final String METHOD_GET_TASK = "GetTask";
    /** 可选控制方法：向对端活动轮追加补充内容（对端未实现时返回 METHOD_NOT_FOUND）。 */
    public static final String METHOD_INTERJECT = "interject";
    /** 可选控制方法：请求对端停止活动轮。 */
    public static final String METHOD_CANCEL = "cancel";

    /** 工作流委托问答服务执行需求分析的技能与参数键。 */
    public static final String SKILL_REQUIREMENT_ANALYSIS = "requirement_analysis";
    public static final String PARAM_ANALYSIS_MODE = "analysisMode";
    public static final String PARAM_REQUIREMENT_CODE = "requirementCode";
    public static final String PARAM_REQUIREMENT_TITLE = "requirementTitle";
    public static final String PARAM_REQUIREMENT_DESCRIPTION = "requirementDescription";
    public static final String PARAM_REQUIREMENT_PRIORITY = "requirementPriority";
    /** 结构化分析产物在 A2aTask.metadata 中的键。 */
    public static final String METADATA_ANALYSIS = "analysis";

    /** 结构化分析产物的结论状态：分析完成。 */
    public static final String ANALYSIS_COMPLETED = "COMPLETED";
    /** 结构化分析产物的结论状态：信息不足，需要补充。 */
    public static final String ANALYSIS_NEEDS_CLARIFICATION = "NEEDS_CLARIFICATION";
    /** 结构化分析产物的结论状态：降级，未取得可用结论。 */
    public static final String ANALYSIS_DEGRADED = "DEGRADED";
    /** 结构化分析产物的结论状态：缺少写授权被拦，需授权后重试。 */
    public static final String ANALYSIS_AUTHORIZATION_REQUIRED = "AUTHORIZATION_REQUIRED";
    /** A2A 1.0 任务状态：进行中（异步委托已登记，后台执行未完成）。 */
    public static final String TASK_STATE_WORKING = "working";
    /** A2A 1.0 任务状态：已完成。 */
    public static final String TASK_STATE_COMPLETED = "completed";
    /** A2A 1.0 任务状态：等待补充信息。 */
    public static final String TASK_STATE_INPUT_REQUIRED = "input-required";
    /** A2A 1.0 任务状态：失败。 */
    public static final String TASK_STATE_FAILED = "failed";
    /** A2A 1.0 任务状态：等待授权（写操作未获授权而被拒）。 */
    public static final String TASK_STATE_AUTH_REQUIRED = "auth-required";
    /** A2A 任务状态扩展：调用方已停止。 */
    public static final String TASK_STATE_CANCELLED = "canceled";

    /** AgentCard 中声明的传输绑定。 */
    public record AgentInterface(String protocolBinding, String protocolVersion, String url) {
    }

    /** AgentCard 中声明的技能。 */
    public record AgentSkill(String id, String name, String description, List<String> tags) {
    }

    /** A2A 1.0 AgentCard，发布于 /.well-known/agent-card.json。 */
    public record AgentCard(
            String name,
            String description,
            String url,
            String version,
            String protocolVersion,
            String preferredTransport,
            List<AgentInterface> supportedInterfaces,
            Map<String, Object> capabilities,
            List<AgentSkill> skills,
            List<String> defaultInputModes,
            List<String> defaultOutputModes) {
    }

    /** 消息片段（文本）。 */
    public record Part(String kind, String text) {

        public static Part text(String text) {
            return new Part("text", text == null ? "" : text);
        }
    }

    /** A2A 消息。 */
    public record A2aMessage(String role, String messageId, List<Part> parts) {

        public String text() {
            if (parts == null) {
                return "";
            }
            StringBuilder sb = new StringBuilder();
            for (Part part : parts) {
                if (part != null && part.text() != null) {
                    sb.append(part.text());
                }
            }
            return sb.toString();
        }
    }

    /** 任务状态。A2A 1.0 使用 input-required / completed / failed 等状态值。 */
    public record A2aTaskStatus(String state, A2aMessage message) {
    }

    /** 任务对象。 */
    public record A2aTask(
            String kind,
            String id,
            String contextId,
            A2aTaskStatus status,
            List<A2aMessage> history,
            Map<String, Object> metadata) {

        public static A2aTask of(String id, String contextId, String state, String text,
                                 Map<String, Object> metadata) {
            A2aMessage message = new A2aMessage("agent", id + "-msg", List.of(Part.text(text)));
            return new A2aTask("task", id, contextId, new A2aTaskStatus(state, message),
                    List.of(), metadata == null ? Map.of() : Map.copyOf(metadata));
        }
    }

    /** 结构化需求分析产物：只含用户可理解的中文摘要与结论状态。 */
    public record RequirementAnalysis(
            String status,
            String summary,
            List<String> risks,
            List<String> suggestions,
            String taskId) {

        public RequirementAnalysis {
            risks = risks == null ? List.of() : List.copyOf(risks);
            suggestions = suggestions == null ? List.of() : List.copyOf(suggestions);
        }
    }

    /** 将结构化分析产物写入 A2aTask.metadata。 */
    public static Map<String, Object> analysisMetadata(RequirementAnalysis analysis) {
        if (analysis == null) {
            return Map.of();
        }
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("status", safe(analysis.status()));
        data.put("summary", safe(analysis.summary()));
        data.put("risks", List.copyOf(analysis.risks()));
        data.put("suggestions", List.copyOf(analysis.suggestions()));
        data.put("taskId", safe(analysis.taskId()));
        return Map.of(METADATA_ANALYSIS, data);
    }

    /**
     * 从 A2aTask.metadata 还原结构化分析产物；跨进程反序列化后 {@code analysis} 为 {@code Map}。
     *
     * @return 契约合法时返回分析产物，缺失或字段类型异常时返回 {@code null}
     */
    public static RequirementAnalysis analysisFromMetadata(Map<String, Object> metadata) {
        if (metadata == null) {
            return null;
        }
        Object raw = metadata.get(METADATA_ANALYSIS);
        if (raw instanceof RequirementAnalysis analysis) {
            return analysis;
        }
        if (!(raw instanceof Map<?, ?> map)) {
            return null;
        }
        String status = stringOf(map.get("status"));
        String summary = stringOf(map.get("summary"));
        String taskId = stringOf(map.get("taskId"));
        if (status.isBlank() || summary.isBlank()) {
            return null;
        }
        return new RequirementAnalysis(status, summary, strings(map.get("risks")),
                strings(map.get("suggestions")), taskId);
    }

    private static String safe(String value) {
        return value == null ? "" : value;
    }

    private static String stringOf(Object value) {
        return value == null ? "" : String.valueOf(value);
    }

    private static List<String> strings(Object value) {
        if (!(value instanceof List<?> items)) {
            return List.of();
        }
        List<String> result = new ArrayList<>();
        for (Object item : items) {
            if (item != null) {
                result.add(String.valueOf(item));
            }
        }
        return List.copyOf(result);
    }

    /** JSON-RPC 2.0 请求。 */
    public record JsonRpcRequest(String jsonrpc, String id, String method, Map<String, Object> params) {
    }

    /** JSON-RPC 2.0 错误。 */
    public record JsonRpcError(int code, String message, String traceId, String data) {
    }

    /** JSON-RPC 2.0 响应。 */
    public record JsonRpcResponse(String jsonrpc, String id, Object result, JsonRpcError error) {

        public static JsonRpcResponse ok(String id, Object result) {
            return new JsonRpcResponse(JSONRPC_VERSION, id, result, null);
        }

        public static JsonRpcResponse fail(String id, int code, String message, String traceId) {
            return new JsonRpcResponse(JSONRPC_VERSION, id, null,
                    new JsonRpcError(code, message, traceId, null));
        }
    }

    /** JSON-RPC 标准错误码。 */
    public static final class ErrorCode {
        public static final int PARSE_ERROR = -32700;
        public static final int INVALID_REQUEST = -32600;
        public static final int METHOD_NOT_FOUND = -32601;
        public static final int INVALID_PARAMS = -32602;
        public static final int INTERNAL_ERROR = -32603;
        /** 协议版本不支持或缺失。 */
        public static final int UNSUPPORTED_PROTOCOL_VERSION = -32001;
        /** 调用方缺少身份或授权上下文。 */
        public static final int UNAUTHORIZED = -32002;

        private ErrorCode() {
        }
    }

    private A2aProtocol() {
    }
}

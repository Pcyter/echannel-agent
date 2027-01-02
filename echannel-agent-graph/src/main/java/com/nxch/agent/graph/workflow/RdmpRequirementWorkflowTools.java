package com.nxch.agent.graph.workflow;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 走需求平台（RDMP）真实数据面的工作流工具实现。
 *
 * <p>只使用 RDMP 已开放的受控 REST 接口：按编号/标识查需求、按版本流转、创建需求、写审批意见。
 * 身份经 {@code X-User-Id} 透传（RDMP 以该头判定操作人，审批动作受「仅审批人可执行」软约束），
 * 追踪经 {@code X-Trace-Id} 贯通。与进程内实现相比，这里的预检与流转都会真正改变业务库状态，
 * 因此调用方必须保持「分析节点只读、落库节点才写」的节点许可约定。</p>
 */
@Slf4j
public class RdmpRequirementWorkflowTools implements RequirementWorkflowTools {

    private static final ObjectMapper MAPPER = new ObjectMapper()
            .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false);

    private static final String HEADER_USER_ID = "X-User-Id";
    private static final String HEADER_TRACE_ID = "X-Trace-Id";
    private static final String HEADER_INTERNAL_TOKEN = "X-Internal-Token";

    /** 落库后处理口径：交回评审（默认）或保持 DRAFT。 */
    public static final String AFTER_PERSIST_SUBMIT_REVIEW = "submit-review";
    public static final String AFTER_PERSIST_NONE = "none";

    private final String baseUrl;
    private final Duration timeout;
    private final String defaultUserId;
    private final String afterPersist;
    private final String internalToken;
    private final HttpClient http;

    public RdmpRequirementWorkflowTools(String baseUrl, Duration timeout, String defaultUserId) {
        this(baseUrl, timeout, defaultUserId, AFTER_PERSIST_SUBMIT_REVIEW, "");
    }

    public RdmpRequirementWorkflowTools(String baseUrl, Duration timeout, String defaultUserId,
                                        String afterPersist) {
        this(baseUrl, timeout, defaultUserId, afterPersist, "");
    }

    public RdmpRequirementWorkflowTools(String baseUrl, Duration timeout, String defaultUserId,
                                        String afterPersist, String internalToken) {
        this.baseUrl = baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl;
        this.timeout = timeout;
        this.defaultUserId = defaultUserId == null || defaultUserId.isBlank() ? "workflow-agent" : defaultUserId;
        this.afterPersist = AFTER_PERSIST_NONE.equalsIgnoreCase(afterPersist == null ? "" : afterPersist.trim())
                ? AFTER_PERSIST_NONE : AFTER_PERSIST_SUBMIT_REVIEW;
        this.internalToken = internalToken == null ? "" : internalToken.trim();
        this.http = HttpClient.newBuilder().connectTimeout(timeout).build();
    }

    @Override
    public List<String> findSimilarRequirements(String title) {
        String keyword = title == null ? "" : title.trim();
        JsonNode data = call("GET", "/api/v1/requirements?keyword=" + encode(keyword) + "&page=1&size=5",
                null, defaultUserId, null, true);
        if (data == null) {
            return List.of();
        }
        List<String> titles = new ArrayList<>();
        for (JsonNode record : data.path("records")) {
            String value = record.path("title").asText("");
            if (!value.isBlank()) {
                titles.add(value);
            }
        }
        return titles;
    }

    @Override
    public ExistingRequirement precheckExisting(PrecheckCommand command) {
        JsonNode view = lookUp(command.requirementId(), command.reqCode(), command.traceId(), command.userId());
        if (view == null) {
            return null;
        }
        return new ExistingRequirement(
                String.valueOf(view.path("id").asLong()),
                view.path("reqCode").asText(""),
                view.path("status").asText(""),
                view.path("version").asInt(0));
    }

    @Override
    public TransitionResult transitionExisting(TransitionCommand command) {
        if (command.requirementId() == null || command.requirementId().isBlank()) {
            throw new IllegalStateException("既有需求流转缺少需求标识");
        }
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("action", command.action());
        body.put("remark", command.opinion());
        body.put("version", command.expectedVersion());
        JsonNode view = call("POST", "/api/v1/requirements/" + encodePath(command.requirementId()) + "/transitions",
                body, userId(command.userId()), command.traceId(), false);
        log.info("rdmp.transition workflowId={} reqCode={} action={} status={} version={}",
                command.workflowId(), view.path("reqCode").asText(""), command.action(),
                view.path("status").asText(""), view.path("version").asInt(0));
        return new TransitionResult(
                String.valueOf(view.path("id").asLong()),
                view.path("reqCode").asText(""),
                view.path("status").asText(""),
                view.path("version").asInt(0));
    }

    @Override
    public PersistedRequirement persistRequirement(PersistCommand command) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("title", command.title());
        body.put("description", command.description());
        if (command.priority() != null && !command.priority().isBlank()) {
            body.put("priority", command.priority());
        }
        // 显式审批人：避免平台防自审兜底把提交人自己挡在评审之外
        if (command.reviewer() != null && !command.reviewer().isBlank()) {
            body.put("reviewer", command.reviewer());
        }
        JsonNode view = call("POST", "/api/v1/requirements", body,
                userId(command.userId()), command.traceId(), false);
        long id = view.path("id").asLong();
        String reqCode = view.path("reqCode").asText("");
        int version = view.path("version").asInt(1);
        if (command.approvalOpinion() != null && !command.approvalOpinion().isBlank()) {
            Map<String, Object> comment = new LinkedHashMap<>();
            comment.put("content", command.approvalOpinion());
            call("POST", "/api/v1/requirements/" + id + "/comments", comment,
                    userId(command.userId()), command.traceId(), true);
        }
        log.info("rdmp.persist workflowId={} reqCode={} id={}", command.workflowId(), reqCode, id);
        if (AFTER_PERSIST_SUBMIT_REVIEW.equals(afterPersist)) {
            // 需求平台创建即 DRAFT；图内审批通过后交回平台评审队列，走平台自己的评审人约束
            submitReview(id, reqCode, version, command);
        }
        return new PersistedRequirement(reqCode);
    }

    /** DRAFT → REVIEWING：把图内已批准的新需求交回需求平台评审队列。 */
    private void submitReview(long id, String reqCode, int version, PersistCommand command) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("action", "submit_review");
        body.put("remark", "流程审批通过，转入需求评审");
        body.put("version", version);
        try {
            JsonNode view = call("POST", "/api/v1/requirements/" + id + "/transitions", body,
                    userId(command.userId()), command.traceId(), false);
            log.info("rdmp.persist.submit-review workflowId={} reqCode={} status={} version={}",
                    command.workflowId(), reqCode, view.path("status").asText(""),
                    view.path("version").asInt(0));
        } catch (RuntimeException e) {
            // 需求已真实创建，不能假装整条链路成功：把「已创建但未进评审」如实抛给上层
            throw new IllegalStateException("需求已创建 " + reqCode + "，但未能进入评审：" + e.getMessage(), e);
        }
    }

    /** 按标识或编号定位需求视图；找不到返回 {@code null}，数据面不可达抛异常（与「不存在」区分）。 */
    private JsonNode lookUp(String requirementId, String reqCode, String traceId, String userId) {
        JsonNode direct = null;
        if (requirementId != null && !requirementId.isBlank() && isNumeric(requirementId)) {
            try {
                JsonNode detail = call("GET", "/api/v1/requirements/" + encodePath(requirementId),
                        null, userId(userId), traceId, true);
                direct = detail == null ? null : detail.path("requirement");
            } catch (RdmpBusinessException e) {
                if (isAuthCode(e.code())) {
                    throw e;
                }
                // 1001 不存在：继续用编号兜底
                direct = null;
            }
            if (direct != null && !direct.isMissingNode() && !direct.isEmpty()) {
                return direct;
            }
        }
        String code = reqCode;
        if ((code == null || code.isBlank()) && requirementId != null && !requirementId.isBlank()) {
            code = requirementId;
        }
        if (code == null || code.isBlank()) {
            return null;
        }
        JsonNode data = call("GET", "/api/v1/requirements?reqCode=" + encode(code) + "&page=1&size=5",
                null, userId(userId), traceId, true);
        if (data == null) {
            return null;
        }
        for (JsonNode record : data.path("records")) {
            if (code.equalsIgnoreCase(record.path("reqCode").asText(""))) {
                return record;
            }
        }
        return null;
    }

    /**
     * 调 RDMP 并解开统一响应体 {@code {code,message,data}}。
     *
     * @param lenient true 表示业务错误或不存在时返回 {@code null}（查询类）；false 表示直接抛业务异常
     */
    private JsonNode call(String method, String path, Map<String, Object> body,
                          String userId, String traceId, boolean lenient) {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(baseUrl + path))
                .timeout(timeout)
                .header("Accept", "application/json")
                .header(HEADER_USER_ID, userId)
                .header(HEADER_TRACE_ID, traceId == null || traceId.isBlank() ? "-" : traceId);
        if (!internalToken.isEmpty()) {
            builder.header(HEADER_INTERNAL_TOKEN, internalToken);
        }
        try {
            if ("POST".equals(method)) {
                String payload = body == null ? "{}" : MAPPER.writeValueAsString(body);
                builder.header("Content-Type", "application/json")
                        .POST(HttpRequest.BodyPublishers.ofString(payload, StandardCharsets.UTF_8));
            } else {
                builder.GET();
            }
            HttpResponse<String> response = http.send(builder.build(), HttpResponse.BodyHandlers.ofString());
            int status = response.statusCode();
            JsonNode root = parse(response.body());
            if (root == null) {
                if (status == 401) {
                    throw new RdmpBusinessException(1013, "请先登录", traceId);
                }
                if (status == 403) {
                    throw new RdmpBusinessException(1016, "无权限访问该资源", traceId);
                }
                if (status == 404) {
                    if (lenient) {
                        return null;
                    }
                    throw new RdmpBusinessException(1001, "需求不存在", traceId);
                }
                if (status == 200) {
                    throw new IllegalStateException("需求平台返回非 JSON 响应，状态码 " + status);
                }
                throw new IllegalStateException("需求平台暂不可用，状态码 " + status);
            }
            int code = root.path("code").asInt(0);
            String message = root.path("message").asText("需求平台返回业务错误");
            String effectiveTraceId = root.path("traceId").asText("");
            if (effectiveTraceId.isBlank()) {
                effectiveTraceId = traceId == null ? "" : traceId;
            }
            // 业务错误优先按响应体口径上报（RDMP 把 1002/1005/1008 等也以 400 返回），便于给用户可读原因；
            // 认证/授权失败（1013/1015/1016）永不按 lenient 吞成「不存在」。
            if (code != 0) {
                if (isAuthCode(code) || status == 401 || status == 403) {
                    throw new RdmpBusinessException(code, message, effectiveTraceId);
                }
                if (lenient) {
                    return null;
                }
                throw new RdmpBusinessException(code, message, effectiveTraceId);
            }
            if (status == 401 || status == 403) {
                throw new RdmpBusinessException(status == 401 ? 1013 : 1016,
                        status == 401 ? "请先登录" : "无权限访问该资源", effectiveTraceId);
            }
            if (status == 404) {
                if (lenient) {
                    return null;
                }
                throw new RdmpBusinessException(1001, "需求不存在", effectiveTraceId);
            }
            if (status != 200) {
                throw new IllegalStateException("需求平台暂不可用，状态码 " + status);
            }
            JsonNode data = root.path("data");
            return data.isMissingNode() ? null : data;
        } catch (RdmpBusinessException e) {
            throw e;
        } catch (IllegalStateException e) {
            throw e;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("需求平台调用被中断", e);
        } catch (Exception e) {
            log.warn("rdmp.call 失败 method={} path={}", method, path, e);
            throw new IllegalStateException("需求平台暂不可达，请稍后重试", e);
        }
    }

    private String userId(String value) {
        return value == null || value.isBlank() ? defaultUserId : value;
    }

    /** 宽松解析响应体：非 JSON（如网关错误页）返回 null，走状态码分支。 */
    private static JsonNode parse(String body) {
        if (body == null || body.isBlank()) {
            return null;
        }
        try {
            return MAPPER.readTree(body);
        } catch (Exception e) {
            return null;
        }
    }

    private static boolean isNumeric(String value) {
        for (char c : value.toCharArray()) {
            if (!Character.isDigit(c)) {
                return false;
            }
        }
        return !value.isEmpty();
    }

    private static String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }

    private static String encodePath(String value) {
        return encode(value);
    }

    /** RDMP 认证/授权失败码：1013 未认证、1015 需改密、1016 无权限。 */
    public static boolean isAuthCode(int code) {
        return code == 1013 || code == 1015 || code == 1016;
    }

    /** RDMP 业务错误（响应体 code≠0），便于调用方与「不可达」区分处理。 */
    public static class RdmpBusinessException extends RuntimeException {

        private final int code;
        private final String traceId;

        public RdmpBusinessException(int code, String message) {
            this(code, message, "");
        }

        public RdmpBusinessException(int code, String message, String traceId) {
            super(message);
            this.code = code;
            this.traceId = traceId == null ? "" : traceId;
        }

        public int code() {
            return code;
        }

        public String traceId() {
            return traceId;
        }
    }
}

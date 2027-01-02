package com.nxch.agent.runtime.rdmp;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.nxch.agent.runtime.config.RdmpProperties;
import com.nxch.agent.common.trace.TraceContext;
import com.nxch.agent.core.tool.ToolException;
import com.nxch.agent.common.api.ApiResponse;
import com.nxch.agent.runtime.dto.RdmpDtos.CreateRequirementRequest;
import com.nxch.agent.common.api.PageResult;
import com.nxch.agent.runtime.dto.RdmpDtos.RequirementDetail;
import com.nxch.agent.runtime.dto.RdmpDtos.RequirementView;
import com.nxch.agent.runtime.dto.RdmpDtos.TransitionRequest;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpStatusCodeException;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;

import java.util.Optional;
import java.util.function.Supplier;

/**
 * RDMP HTTP 客户端。app 与 rdmp 编译零依赖，仅通过 8084 的 REST 接口交互。
 * 统一处理 ApiResponse{code!=0} → ToolException，错误码进入异常 message 供证据链使用。
 */
@Component
public class RdmpClient {

    static final String TOOL_CREATE = "rdmp_requirement_create";
    static final String TOOL_APPROVE = "rdmp_requirement_approve";
    static final String TOOL_QUERY = "rdmp_requirement_query";
    static final String TOOL_REJECT = "rdmp_requirement_reject";

    private static final ParameterizedTypeReference<ApiResponse<RequirementView>> VIEW_TYPE =
            new ParameterizedTypeReference<>() {
            };
    private static final ParameterizedTypeReference<ApiResponse<RequirementDetail>> DETAIL_TYPE =
            new ParameterizedTypeReference<>() {
            };
    private static final ParameterizedTypeReference<ApiResponse<PageResult<RequirementView>>> PAGE_TYPE =
            new ParameterizedTypeReference<>() {
            };

    private final RestClient rest;
    private final String internalToken;

    public RdmpClient(RdmpProperties props) {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(props.getConnectTimeoutMs());
        factory.setReadTimeout(props.getReadTimeoutMs());
        this.internalToken = props.getInternalToken();
        this.rest = RestClient.builder()
                .baseUrl(props.getBaseUrl())
                .requestFactory(factory)
                .build();
    }

    private org.springframework.http.HttpHeaders internalHeaders() {
        org.springframework.http.HttpHeaders headers = new org.springframework.http.HttpHeaders();
        if (!internalToken.isEmpty()) {
            headers.set("X-Internal-Token", internalToken);
        }
        return headers;
    }

    /**
     * 执行请求并统一错误语义。
     *
     * <p>RDMP 的业务错误（如 1004 编码重复）以 HTTP 4xx 返回，错误体仍是
     * {@code {code,message,data,traceId}}。此处把 4xx/5xx 响应体解析回同一结构，
     * 让错误码统一经 {@link #unwrap} 转成 {@code RDMP code=NNNN}（取体里的业务码，
     * 解析不到时回落 HTTP 状态码），而不是把裸 HTTP 报文透给对话层。</p>
     */
    private <T> T call(String tool, Supplier<ApiResponse<T>> supplier) {
        try {
            return unwrap(tool, supplier.get());
        } catch (HttpStatusCodeException e) {
            throw new ToolException(tool, "RDMP code=" + errorCode(e)
                    + " " + nullToEmpty(errorMessage(e)) + " traceId=" + nullToEmpty(errorTraceId(e)));
        } catch (ResourceAccessException e) {
            // D-07：连接不可达/上游故障不得与「需求不存在」混淆——文案必须带「需求平台」，
            // UserFacingText.classify 据此命中「平台暂时不可用」分支而非「数据不存在」。
            throw new RdmpUnavailableException(tool, "需求平台暂时不可用（" + tool + "）：" + e.getMessage(), e);
        }
    }

    private static final ObjectMapper MAPPER = new ObjectMapper();

    /** 取错误体中的业务错误码；非 JSON/无业务码时按 HTTP 状态归一（401→1013 未认证，403→1016 无权限）。 */
    private static int errorCode(HttpStatusCodeException e) {
        String body = e.getResponseBodyAsString();
        if (body != null && !body.isBlank()) {
            try {
                JsonNode node = MAPPER.readTree(body);
                JsonNode code = node.get("code");
                if (code != null && code.isNumber() && code.asInt() != 0) {
                    return code.asInt();
                }
            } catch (Exception ignored) {
                // 错误体非 JSON 时回落 HTTP 状态码
            }
        }
        int status = e.getStatusCode().value();
        if (status == 401) {
            return 1013;
        }
        if (status == 403) {
            return 1016;
        }
        return status;
    }

    /** 从错误响应体中取 message；非 JSON 时给出不含上游 HTML/堆栈的安全文案。 */
    private static String errorMessage(HttpStatusCodeException e) {
        String parsed = parseErrorField(e, "message", "");
        if (!parsed.isBlank()) {
            return parsed;
        }
        return switch (errorCode(e)) {
            case 1013 -> "请先登录";
            case 1016 -> "无权限访问该资源";
            default -> "HTTP " + e.getStatusCode().value();
        };
    }

    private static String errorTraceId(HttpStatusCodeException e) {
        return parseErrorField(e, "traceId", "");
    }

    private static String parseErrorField(HttpStatusCodeException e, String field, String fallback) {
        String body = e.getResponseBodyAsString();
        if (body == null || body.isBlank()) {
            return fallback;
        }
        try {
            JsonNode node = MAPPER.readTree(body);
            JsonNode value = node.get(field);
            return value == null || value.isNull() ? fallback : value.asText(fallback);
        } catch (Exception ex) {
            return fallback;
        }
    }

    // [11] 数据面出口：整条对话链路真正改数据的位置，就是下面的创建/流转（含驳回）两个方法。
    // 来源是 [10] 的工具实现与运行时审批编排；去向是需求平台 HTTP 接口；正常信号是解包出 RequirementView。
    // 失败分界：4xx/5xx 包成 ToolException（带 code/msg/traceId），连不上包成 RdmpUnavailableException
    //（文案必带「需求平台」，避免与「需求不存在」混淆）。
    // 请求必须带同源 X-Trace-Id，数据面日志才能与对话侧按 traceId 串成一条链。
    /** U05 新增需求。 */
    public RequirementView create(CreateRequirementRequest body, String userId) {
        return call(TOOL_CREATE, () -> rest.post()
                .uri("/api/v1/requirements")
                .header("Content-Type", "application/json")
                .header("X-User-Id", userId)
                .header("X-Trace-Id", TraceContext.traceIdOr("-"))
                .headers(h -> h.putAll(internalHeaders()))
                .body(body)
                .retrieve()
                .body(VIEW_TYPE));
    }

    // [11] 同属写出口：approve 与 reject 都经这一个方法，按 body.action 分流工具别名。
    /** U09 审批流转：approve 固定走审批工具别名，reject 走驳回工具别名。 */
    public RequirementView transition(long id, TransitionRequest body, String userId) {
        String tool = "reject".equals(body == null ? null : body.action()) ? TOOL_REJECT : TOOL_APPROVE;
        return call(tool, () -> rest.post()
                .uri("/api/v1/requirements/{id}/transitions", id)
                .header("Content-Type", "application/json")
                .header("X-User-Id", userId)
                .header("X-Trace-Id", TraceContext.traceIdOr("-"))
                .headers(h -> h.putAll(internalHeaders()))
                .body(body)
                .retrieve()
                .body(VIEW_TYPE));
    }

    /** U07 详情（审批取 version 用）。 */
    public RequirementDetail detail(long id) {
        return call(TOOL_APPROVE, () -> rest.get()
                .uri("/api/v1/requirements/{id}", id)
                .header("X-User-Id", "agent-reader")
                .headers(h -> h.putAll(internalHeaders()))
                .retrieve()
                .body(DETAIL_TYPE));
    }

    /** U06 分页查询。 */
    public PageResult<RequirementView> page(String status, String priority, String type,
                                            String keyword, int page, int size) {
        return page(status, priority, type, keyword, null, page, size);
    }

    /** U06 分页查询 + 可选需求编码精确过滤（reqCode eq 条件，不退化为标题模糊匹配）。 */
    public PageResult<RequirementView> page(String status, String priority, String type,
                                            String keyword, String reqCode, int page, int size) {
        int p = Math.max(page, 1);
        int s = size <= 0 ? 20 : Math.min(size, 100);
        return call(TOOL_QUERY, () -> rest.get()
                .uri(uri -> {
                    uri.path("/api/v1/requirements")
                            .queryParamIfPresent("status", Optional.ofNullable(status))
                            .queryParamIfPresent("priority", Optional.ofNullable(priority))
                            .queryParamIfPresent("type", Optional.ofNullable(type))
                            .queryParamIfPresent("keyword", Optional.ofNullable(keyword))
                            .queryParamIfPresent("reqCode", Optional.ofNullable(reqCode));
                    return uri.queryParam("page", p)
                            .queryParam("size", s)
                            .build();
                })
                .header("X-User-Id", "agent-reader")
                .headers(h -> h.putAll(internalHeaders()))
                .retrieve()
                .body(PAGE_TYPE));
    }

    private static <T> T unwrap(String tool, ApiResponse<T> resp) {
        if (resp == null) {
            throw new ToolException(tool, "上游无响应体");
        }
        if (resp.code() != 0) {
            throw new ToolException(tool, "RDMP code=" + resp.code() + " " + nullToEmpty(resp.message())
                    + " traceId=" + nullToEmpty(resp.traceId()));
        }
        return resp.data();
    }

    private static String nullToEmpty(String s) {
        return s == null ? "" : s;
    }
}

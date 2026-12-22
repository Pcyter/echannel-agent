package com.nxch.agent.app.rdmp;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.nxch.agent.app.config.RdmpProperties;
import com.nxch.agent.core.guard.TraceContext;
import com.nxch.agent.core.tool.ToolException;
import com.nxch.agent.app.rdmp.RdmpDtos.ApiResponse;
import com.nxch.agent.app.rdmp.RdmpDtos.CreateProjectRequest;
import com.nxch.agent.app.rdmp.RdmpDtos.CreateRequirementRequest;
import com.nxch.agent.app.rdmp.RdmpDtos.PageResult;
import com.nxch.agent.app.rdmp.RdmpDtos.ProjectDetail;
import com.nxch.agent.app.rdmp.RdmpDtos.ProjectView;
import com.nxch.agent.app.rdmp.RdmpDtos.RequirementDetail;
import com.nxch.agent.app.rdmp.RdmpDtos.RequirementView;
import com.nxch.agent.app.rdmp.RdmpDtos.TransitionRequest;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpStatusCodeException;
import org.springframework.web.client.RestClient;

import java.util.List;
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
    static final String TOOL_PROJECT_CREATE = "rdmp_project_create";
    static final String TOOL_PROJECT_QUERY = "rdmp_project_query";
    static final String TOOL_PROJECT_ARCHIVE = "rdmp_project_archive";

    private static final ParameterizedTypeReference<ApiResponse<RequirementView>> VIEW_TYPE =
            new ParameterizedTypeReference<>() {
            };
    private static final ParameterizedTypeReference<ApiResponse<RequirementDetail>> DETAIL_TYPE =
            new ParameterizedTypeReference<>() {
            };
    private static final ParameterizedTypeReference<ApiResponse<PageResult<RequirementView>>> PAGE_TYPE =
            new ParameterizedTypeReference<>() {
            };
    private static final ParameterizedTypeReference<ApiResponse<ProjectView>> PROJECT_VIEW_TYPE =
            new ParameterizedTypeReference<>() {
            };
    private static final ParameterizedTypeReference<ApiResponse<List<ProjectView>>> PROJECT_LIST_TYPE =
            new ParameterizedTypeReference<>() {
            };
    private static final ParameterizedTypeReference<ApiResponse<ProjectDetail>> PROJECT_DETAIL_TYPE =
            new ParameterizedTypeReference<>() {
            };

    private final RestClient rest;

    public RdmpClient(RdmpProperties props) {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(props.getConnectTimeoutMs());
        factory.setReadTimeout(props.getReadTimeoutMs());
        this.rest = RestClient.builder()
                .baseUrl(props.getBaseUrl())
                .requestFactory(factory)
                .build();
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
        }
    }

    private static final ObjectMapper MAPPER = new ObjectMapper();

    /** 取错误体中的业务错误码；解析不到时回落 HTTP 状态码。 */
    private static int errorCode(HttpStatusCodeException e) {
        String body = e.getResponseBodyAsString();
        if (body != null && !body.isBlank()) {
            try {
                JsonNode node = MAPPER.readTree(body);
                JsonNode code = node.get("code");
                if (code != null && code.isNumber()) {
                    return code.asInt();
                }
            } catch (Exception ignored) {
                // 错误体非 JSON 时回落 HTTP 状态码
            }
        }
        return e.getStatusCode().value();
    }

    /** 从错误响应体中取 message；解析失败时回落到原始报文。 */
    private static String errorMessage(HttpStatusCodeException e) {
        return parseErrorField(e, "message", e.getResponseBodyAsString());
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
            return value == null || value.isNull() ? fallback : value.asText();
        } catch (Exception ex) {
            return fallback;
        }
    }

    /** U05 新增需求。 */
    public RequirementView create(CreateRequirementRequest body, String userId) {
        return call(TOOL_CREATE, () -> rest.post()
                .uri("/api/v1/requirements")
                .header("Content-Type", "application/json")
                .header("X-User-Id", userId)
                .header("X-Trace-Id", TraceContext.traceIdOr("-"))
                .body(body)
                .retrieve()
                .body(VIEW_TYPE));
    }

    /** U09 审批流转（action 由调用方给定，本期固定 approve）。 */
    public RequirementView transition(long id, TransitionRequest body, String userId) {
        return call(TOOL_APPROVE, () -> rest.post()
                .uri("/api/v1/requirements/{id}/transitions", id)
                .header("Content-Type", "application/json")
                .header("X-User-Id", userId)
                .header("X-Trace-Id", TraceContext.traceIdOr("-"))
                .body(body)
                .retrieve()
                .body(VIEW_TYPE));
    }

    /** U07 详情（审批取 version 用）。 */
    public RequirementDetail detail(long id) {
        return call(TOOL_APPROVE, () -> rest.get()
                .uri("/api/v1/requirements/{id}", id)
                .header("X-User-Id", "agent-reader")
                .retrieve()
                .body(DETAIL_TYPE));
    }

    /** U06 分页查询。 */
    public PageResult<RequirementView> page(Long projectId, String status, String priority, String type,
                                            String keyword, int page, int size) {
        int p = Math.max(page, 1);
        int s = size <= 0 ? 20 : Math.min(size, 100);
        return call(TOOL_QUERY, () -> rest.get()
                .uri(uri -> uri.path("/api/v1/requirements")
                        .queryParamIfPresent("projectId", java.util.Optional.ofNullable(projectId))
                        .queryParamIfPresent("status", java.util.Optional.ofNullable(status))
                        .queryParamIfPresent("priority", java.util.Optional.ofNullable(priority))
                        .queryParamIfPresent("type", java.util.Optional.ofNullable(type))
                        .queryParamIfPresent("keyword", java.util.Optional.ofNullable(keyword))
                        .queryParam("page", p)
                        .queryParam("size", s)
                        .build())
                .header("X-User-Id", "agent-reader")
                .retrieve()
                .body(PAGE_TYPE));
    }

    /** U01 创建项目。 */
    public ProjectView createProject(CreateProjectRequest body, String userId) {
        return call(TOOL_PROJECT_CREATE, () -> rest.post()
                .uri("/api/v1/projects")
                .header("Content-Type", "application/json")
                .header("X-User-Id", userId)
                .header("X-Trace-Id", TraceContext.traceIdOr("-"))
                .body(body)
                .retrieve()
                .body(PROJECT_VIEW_TYPE));
    }

    /** U02 项目列表。 */
    public List<ProjectView> listProjects() {
        return call(TOOL_PROJECT_QUERY, () -> rest.get()
                .uri("/api/v1/projects")
                .header("X-User-Id", "agent-reader")
                .retrieve()
                .body(PROJECT_LIST_TYPE));
    }

    /** U03 项目详情。 */
    public ProjectDetail projectDetail(long id) {
        return call(TOOL_PROJECT_QUERY, () -> rest.get()
                .uri("/api/v1/projects/{id}", id)
                .header("X-User-Id", "agent-reader")
                .retrieve()
                .body(PROJECT_DETAIL_TYPE));
    }

    /** U04 归档项目（幂等）。 */
    public ProjectView archiveProject(long id, String userId) {
        return call(TOOL_PROJECT_ARCHIVE, () -> rest.post()
                .uri("/api/v1/projects/{id}/archive", id)
                .header("X-User-Id", userId)
                .header("X-Trace-Id", TraceContext.traceIdOr("-"))
                .retrieve()
                .body(PROJECT_VIEW_TYPE));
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

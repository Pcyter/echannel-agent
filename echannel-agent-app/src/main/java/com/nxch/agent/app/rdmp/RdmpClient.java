package com.nxch.agent.app.rdmp;

import com.nxch.agent.app.config.RdmpProperties;
import com.nxch.agent.core.guard.TraceContext;
import com.nxch.agent.core.tool.ToolException;
import com.nxch.agent.app.rdmp.RdmpDtos.ApiResponse;
import com.nxch.agent.app.rdmp.RdmpDtos.CreateRequirementRequest;
import com.nxch.agent.app.rdmp.RdmpDtos.PageResult;
import com.nxch.agent.app.rdmp.RdmpDtos.RequirementDetail;
import com.nxch.agent.app.rdmp.RdmpDtos.RequirementView;
import com.nxch.agent.app.rdmp.RdmpDtos.TransitionRequest;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.util.List;

/**
 * RDMP HTTP 客户端。app 与 rdmp 编译零依赖，仅通过 8084 的 REST 接口交互。
 * 统一处理 ApiResponse{code!=0} → ToolException，错误码进入异常 message 供证据链使用。
 */
@Component
public class RdmpClient {

    static final String TOOL_CREATE = "rdmp_requirement_create";
    static final String TOOL_APPROVE = "rdmp_requirement_approve";
    static final String TOOL_QUERY = "rdmp_requirement_query";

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

    public RdmpClient(RdmpProperties props) {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(props.getConnectTimeoutMs());
        factory.setReadTimeout(props.getReadTimeoutMs());
        this.rest = RestClient.builder()
                .baseUrl(props.getBaseUrl())
                .requestFactory(factory)
                .build();
    }

    /** U05 新增需求。 */
    public RequirementView create(CreateRequirementRequest body, String userId) {
        ApiResponse<RequirementView> resp = rest.post()
                .uri("/api/v1/requirements")
                .header("Content-Type", "application/json")
                .header("X-User-Id", userId)
                .header("X-Trace-Id", TraceContext.traceIdOr("-"))
                .body(body)
                .retrieve()
                .body(VIEW_TYPE);
        return unwrap(TOOL_CREATE, resp);
    }

    /** U09 审批流转（action 由调用方给定，本期固定 approve）。 */
    public RequirementView transition(long id, TransitionRequest body, String userId) {
        ApiResponse<RequirementView> resp = rest.post()
                .uri("/api/v1/requirements/{id}/transitions", id)
                .header("Content-Type", "application/json")
                .header("X-User-Id", userId)
                .header("X-Trace-Id", TraceContext.traceIdOr("-"))
                .body(body)
                .retrieve()
                .body(VIEW_TYPE);
        return unwrap(TOOL_APPROVE, resp);
    }

    /** U07 详情（审批取 version 用）。 */
    public RequirementDetail detail(long id) {
        ApiResponse<RequirementDetail> resp = rest.get()
                .uri("/api/v1/requirements/{id}", id)
                .header("X-User-Id", "agent-reader")
                .retrieve()
                .body(DETAIL_TYPE);
        return unwrap(TOOL_APPROVE, resp);
    }

    /** U06 分页查询。 */
    public PageResult<RequirementView> page(Long projectId, String status, String priority, String type,
                                            String keyword, int page, int size) {
        int p = Math.max(page, 1);
        int s = size <= 0 ? 20 : Math.min(size, 100);
        ApiResponse<PageResult<RequirementView>> resp = rest.get()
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
                .body(PAGE_TYPE);
        return unwrap(TOOL_QUERY, resp);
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

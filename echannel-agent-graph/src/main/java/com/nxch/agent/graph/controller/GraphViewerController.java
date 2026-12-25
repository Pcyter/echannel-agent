package com.nxch.agent.graph.controller;

import com.nxch.agent.graph.workflow.GraphViewQuery;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 流程视图的只读查询入口：结构图与执行轨迹。
 *
 * <p>只读边界写在实现里：本类只调用 {@link GraphViewQuery}，不持有写路径，
 * 因此不存在通过查看接口推进流程的可能。失败时返回可读中文说明，
 * 不向外暴露异常类名或内部标识。</p>
 */
@RestController
@RequestMapping("/api/v1/workflows/debug")
public class GraphViewerController {

    /** 结构图生成失败。 */
    public static final int CODE_DIAGRAM_UNAVAILABLE = 1011;
    /** 轨迹读取失败。 */
    public static final int CODE_TRACE_UNAVAILABLE = 1012;

    private static final Logger log = LoggerFactory.getLogger(GraphViewerController.class);

    private final GraphViewQuery query;

    public GraphViewerController(GraphViewQuery query) {
        this.query = query;
    }

    /** 流程结构图：{@code type=mermaid}（默认）或 {@code type=plantuml}。 */
    @GetMapping("/diagram")
    public ApiResponse<GraphViewQuery.GraphDiagram> diagram(
            @RequestParam(value = "type", required = false) String type,
            @RequestHeader(value = "X-Trace-Id", required = false) String traceId) {
        try {
            return ApiResponse.ok(query.diagram(type), traceId);
        } catch (RuntimeException e) {
            log.warn("生成流程结构图失败 traceId={}", traceId, e);
            return ApiResponse.fail(CODE_DIAGRAM_UNAVAILABLE, "流程结构图暂不可用，请稍后重试", traceId);
        }
    }

    /** 流程实例的执行轨迹；未知实例返回空数组。 */
    @GetMapping("/trace/{workflowId}")
    public ApiResponse<List<GraphViewQuery.GraphTraceStep>> trace(
            @PathVariable String workflowId,
            @RequestHeader(value = "X-Trace-Id", required = false) String traceId) {
        try {
            return ApiResponse.ok(query.trace(workflowId), traceId);
        } catch (RuntimeException e) {
            log.warn("读取流程轨迹失败 workflowId={} traceId={}", workflowId, traceId, e);
            return ApiResponse.fail(CODE_TRACE_UNAVAILABLE, "流程轨迹暂不可用，请稍后重试", traceId);
        }
    }
}

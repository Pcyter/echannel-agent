package com.nxch.agent.rdmp.controller;

import com.nxch.agent.common.api.ApiResponse;
import com.nxch.agent.rdmp.service.StatsService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * 状态统计（U12/F01，端点 {@code GET /api/v1/requirements/stats}）。
 *
 * <p>依赖 {@link StatsService} 返回全局 8 状态计数（含 0 值），不接受维度入参；只读，无新增日志。</p>
 */
@RestController
@RequiredArgsConstructor
public class StatsController {

    private final StatsService statsService;

    /**
     * U12 GET {@code /api/v1/requirements/stats}：返回全局 8 状态的需求计数（含 0 值）。
     * 只读，无入参，不按部门/类型等维度拆分；返回 {@code code=0} 与状态到数量的映射。
     */
    @GetMapping("/api/v1/requirements/stats")
    public ApiResponse<Map<String, Long>> stats() {
        return ApiResponse.ok(statsService.statusCounts());
    }
}

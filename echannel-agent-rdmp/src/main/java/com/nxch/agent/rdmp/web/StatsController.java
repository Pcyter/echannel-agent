package com.nxch.agent.rdmp.web;

import com.nxch.agent.rdmp.service.StatsService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * 状态统计（U12/F01）：全局口径，8 状态含 0 值。
 * 项目管理能力已下线，遗留的 projectId 查询参数被 Spring 默认忽略。
 */
@RestController
public class StatsController {

    private final StatsService statsService;

    public StatsController(StatsService statsService) {
        this.statsService = statsService;
    }

    @GetMapping("/api/v1/requirements/stats")
    public ApiResponse<Map<String, Long>> stats() {
        return ApiResponse.ok(statsService.statusCounts());
    }
}

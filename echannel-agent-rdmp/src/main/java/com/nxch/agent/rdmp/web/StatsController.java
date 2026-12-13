package com.nxch.agent.rdmp.web;

import com.nxch.agent.rdmp.service.StatsService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * 状态统计（U12/F01）：按项目或全局，8 状态含 0 值。
 */
@RestController
public class StatsController {

    private final StatsService statsService;

    public StatsController(StatsService statsService) {
        this.statsService = statsService;
    }

    @GetMapping("/api/v1/requirements/stats")
    public ApiResponse<Map<String, Long>> stats(@RequestParam(required = false) Long projectId) {
        return ApiResponse.ok(statsService.statusCounts(projectId));
    }
}

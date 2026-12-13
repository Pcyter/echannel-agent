package com.nxch.agent.gateway.web;

import com.nxch.agent.gateway.service.HealthProbeService;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * G03：网关聚合健康接口。前端 health.ts 改为读此接口，不再浏览器直连上游（CORS 消失）。
 */
@RestController
@RequestMapping("/api/v1/gateway")
public class GatewayHealthController {

    private final HealthProbeService probeService;

    public GatewayHealthController(HealthProbeService probeService) {
        this.probeService = probeService;
    }

    /** 返回各目标 UP/DOWN + checkedAt + detail。 */
    @GetMapping("/health")
    public Map<String, Object> health() {
        List<HealthProbeService.TargetHealth> targets = probeService.snapshot();
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("code", 0);
        body.put("message", "ok");
        body.put("targets", targets);
        body.put("traceId", "-");
        return body;
    }

    /** 单目标状态（管理页状态点用）。 */
    @GetMapping("/health/{id}")
    public HealthProbeService.TargetHealth healthOne(@PathVariable String id) {
        return probeService.get(id);
    }
}

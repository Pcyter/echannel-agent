package com.nxch.agent.gateway.web;

import com.nxch.agent.gateway.config.GatewayProps;
import com.nxch.agent.gateway.service.HealthProbeService;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * G02：网关路由表只读接口。D3 决策 yml 起步，预置路由 builtin=true 不可删，
 * 管理页由 localStorage 改为读此接口（只读展示）。
 */
@RestController
@RequestMapping("/api/v1/gateway")
public class GatewayRoutesController {

    private final GatewayProps props;
    private final HealthProbeService probeService;

    public GatewayRoutesController(GatewayProps props, HealthProbeService probeService) {
        this.props = props;
        this.probeService = probeService;
    }

    @GetMapping("/routes")
    public Map<String, Object> routes() {
        List<Map<String, Object>> routes = new ArrayList<>();
        for (GatewayProps.Probe p : props.getProbes()) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("id", p.getId());
            row.put("name", p.getName());
            row.put("prefix", p.getPrefix());
            row.put("target", p.getUri());
            row.put("builtin", true);
            row.put("enabled", true);
            row.put("status", probeService.get(p.getId()).status());
            routes.add(row);
        }
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("code", 0);
        body.put("message", "ok");
        body.put("source", "server-yml");
        body.put("routes", routes);
        body.put("traceId", "-");
        return body;
    }
}

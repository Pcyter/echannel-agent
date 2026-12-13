package com.nxch.agent.gateway.service;

import com.fasterxml.jackson.annotation.JsonFormat;
import com.nxch.agent.gateway.config.GatewayProps;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

/**
 * G03：服务端 30s 轮询各上游 /actuator/health，结果写内存表。
 *
 * <p>用 JDK HttpClient（零额外依赖），并发探测、超时 2s、失败不重试、不拦截业务请求。
 * 探活由网关后端发起，浏览器只读聚合结果，彻底消除 CORS（Q2 裁决落地）。</p>
 */
@Service
public class HealthProbeService {

    private static final Logger log = LoggerFactory.getLogger(HealthProbeService.class);

    private final GatewayProps props;
    private final HttpClient httpClient;
    private final Map<String, TargetHealth> healthTable = new LinkedHashMap<>();

    public HealthProbeService(GatewayProps props) {
        this.props = props;
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofMillis(props.getHealth().getTimeoutMs()))
                .build();
    }

    /** 启动时立即探一次，之后按 gateway.health.interval-ms 周期刷新。 */
    @Scheduled(initialDelay = 0, fixedDelayString = "${gateway.health.interval-ms:30000}")
    public void probeAll() {
        for (GatewayProps.Probe target : props.getProbes()) {
            TargetHealth result = probe(target);
            synchronized (healthTable) {
                healthTable.put(target.getId(), result);
            }
        }
    }

    private TargetHealth probe(GatewayProps.Probe target) {
        String url = target.getUri().replaceAll("/$", "") + "/actuator/health";
        try {
            HttpRequest req = HttpRequest.newBuilder(URI.create(url))
                    .timeout(Duration.ofMillis(props.getHealth().getTimeoutMs()))
                    .GET()
                    .build();
            HttpResponse<String> resp = httpClient.send(req, HttpResponse.BodyHandlers.ofString());
            boolean up = resp.statusCode() == 200 && resp.body() != null
                    && resp.body().contains("UP");
            return new TargetHealth(target.getId(), target.getName(), target.getPrefix(),
                    up ? "UP" : "DOWN", LocalDateTime.now(), truncate(resp.body()));
        } catch (Exception e) {
            log.debug("探活失败 target={} url={} err={}", target.getId(), url, e.toString());
            return new TargetHealth(target.getId(), target.getName(), target.getPrefix(),
                    "DOWN", LocalDateTime.now(), " unreachable: " + e.getClass().getSimpleName());
        }
    }

    /** 返回快照供聚合接口使用。 */
    public List<TargetHealth> snapshot() {
        synchronized (healthTable) {
            return new ArrayList<>(healthTable.values());
        }
    }

    /** 供 G03 管理页按 id 查单个目标状态。 */
    public TargetHealth get(String id) {
        synchronized (healthTable) {
            return healthTable.getOrDefault(id,
                    new TargetHealth(id, id, "", "UNKNOWN", LocalDateTime.now(), " not probed yet"));
        }
    }

    /** 路由表只读展示（G02）用：预置目标 id 集合。 */
    public List<String> builtinIds() {
        List<String> ids = new ArrayList<>();
        for (GatewayProps.Probe p : props.getProbes()) {
            ids.add(p.getId());
        }
        return Collections.unmodifiableList(ids);
    }

    private static String truncate(String s) {
        if (s == null) {
            return "";
        }
        return s.length() > 120 ? s.substring(0, 120) + "..." : s;
    }

    /** 探活结果快照（不可变记录）。checkedAt 固定毫秒精度 ISO 串，前端可直接 Date.parse。 */
    public record TargetHealth(String id, String name, String prefix, String status,
                               @JsonFormat(pattern = "yyyy-MM-dd'T'HH:mm:ss.SSS") LocalDateTime checkedAt,
                               String detail) {
    }
}

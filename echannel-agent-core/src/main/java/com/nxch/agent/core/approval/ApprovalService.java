package com.nxch.agent.core.approval;

import com.nxch.agent.core.runtime.RiskLevel;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 审批状态机：pending -> approved / rejected / expired(默认拒绝)。
 * 无外部依赖，便于单测；生产可替换为落库实现。
 */
@Component
public class ApprovalService {

    private final Map<String, ApprovalRequest> store = new ConcurrentHashMap<>();
    private final Clock clock;
    private final Duration timeout;

    @Autowired
    public ApprovalService(@Value("${agent.approval.timeout-minutes:10}") long timeoutMinutes) {
        this(Clock.systemUTC(), Duration.ofMinutes(timeoutMinutes));
    }

    public ApprovalService(Clock clock, Duration timeout) {
        this.clock = clock;
        this.timeout = timeout;
    }

    public ApprovalRequest submit(String taskId, String traceId, String requester,
                                  String action, RiskLevel risk) {
        Instant now = clock.instant();
        ApprovalRequest request = new ApprovalRequest(
                UUID.randomUUID().toString(), taskId, traceId, requester, action, risk,
                now, now.plus(timeout));
        store.put(request.getId(), request);
        return request;
    }

    public ApprovalRequest decide(String id, ApprovalState decision, String decidedBy, String comment) {
        ApprovalRequest request = require(id);
        request.decide(decision, decidedBy, comment, clock.instant());
        return request;
    }

    public Optional<ApprovalRequest> find(String id) {
        ApprovalRequest request = store.get(id);
        if (request == null) {
            return Optional.empty();
        }
        if (request.isExpired(clock.instant())) {
            request.expire(clock.instant());
        }
        return Optional.of(request);
    }

    public ApprovalRequest require(String id) {
        return find(id).orElseThrow(() -> new IllegalArgumentException("审批单不存在: " + id));
    }

    public List<ApprovalRequest> pending() {
        Instant now = clock.instant();
        return store.values().stream()
                .peek(r -> {
                    if (r.isExpired(now)) {
                        r.expire(now);
                    }
                })
                .filter(r -> r.getState() == ApprovalState.PENDING)
                .toList();
    }

    /** 供定时任务调用，批量过期 */
    public int expireAll() {
        Instant now = clock.instant();
        int count = 0;
        for (ApprovalRequest request : store.values()) {
            if (request.isExpired(now)) {
                request.expire(now);
                count++;
            }
        }
        return count;
    }

    public int size() {
        return store.size();
    }
}

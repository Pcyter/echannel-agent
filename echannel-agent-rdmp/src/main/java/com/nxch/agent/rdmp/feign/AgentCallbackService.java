package com.nxch.agent.rdmp.feign;

import com.nxch.agent.rdmp.entity.ReqHistory;
import com.nxch.agent.rdmp.entity.ReqRequirement;
import com.nxch.agent.rdmp.mapper.ReqHistoryMapper;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * FR-03-06 / BR-15：审批通过后回调 app 创建 Agent 任务（尽力而为，不阻塞主流程）。
 *
 * <p>关键约束（方案 12 D2）：① 只在 approve 动作成功后触发；② 事务提交后异步执行，
 * 失败不回滚审批、不抛给用户；③ packageId = 需求编号 + 流转 version 天然幂等；
 * ④ Feign 超时 1s/3s；⑤ 降级只记 WARN 日志 + 一条 REQ 历史备注。</p>
 */
@Service
public class AgentCallbackService {

    private static final Logger log = LoggerFactory.getLogger(AgentCallbackService.class);

    private final AgentClient agentClient;
    private final ReqHistoryMapper historyMapper;
    private final ExecutorService executor = Executors.newFixedThreadPool(2, r -> {
        Thread t = new Thread(r, "rdmp-approval-callback");
        t.setDaemon(true);
        return t;
    });

    public AgentCallbackService(AgentClient agentClient, ReqHistoryMapper historyMapper) {
        this.agentClient = agentClient;
        this.historyMapper = historyMapper;
    }

    /**
     * 在事务提交后异步触发回调。由 RequirementService.transition 在 approve 成功后调用。
     *
     * @param requirement 审批后的需求（状态已为 SCHEDULED）
     * @param operator    操作人
     */
    public void onApprovedAfterCommit(ReqRequirement requirement, String operator) {
        Runnable task = () -> dispatch(requirement, operator);
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    executor.execute(task);
                }
            });
        } else {
            executor.execute(task);
        }
    }

    private void dispatch(ReqRequirement requirement, String operator) {
        String packageId = requirement.getReqCode() + "-V" + requirement.getVersion();
        TaskDispatchRequest request = new TaskDispatchRequest(
                packageId,
                "需求审批通过，启动研发任务：" + requirement.getTitle(),
                List.of(new TaskDispatchRequest.WorkerSpec("analyst", List.of()),
                        new TaskDispatchRequest.WorkerSpec("developer", List.of())),
                new TaskDispatchRequest.Acceptance(10, false, false),
                new TaskDispatchRequest.Expected(List.of(), List.of(), List.of())
        );
        try {
            TaskDispatchResponse resp = agentClient.run(request);
            if (resp == null || resp.code() != 0) {
                String reason = resp == null ? "empty response" : resp.message();
                log.warn("[FR-03-06] 审批回调降级 req={} packageId={} reason={}",
                        requirement.getReqCode(), packageId, reason);
                writeFallbackHistory(requirement, operator, "回调降级: " + reason);
            } else {
                log.info("[FR-03-06] 审批回调成功 req={} packageId={} degraded={}",
                        requirement.getReqCode(), packageId,
                        resp.data() != null && resp.data().degraded());
            }
        } catch (Exception e) {
            log.warn("[FR-03-06] 审批回调失败（不影响审批）req={} packageId={} err={}",
                    requirement.getReqCode(), packageId, e.toString());
            writeFallbackHistory(requirement, operator, "回调失败: " + e.getClass().getSimpleName());
        }
    }

    /** 失败留痕：写一条历史备注（不产生 COMMENT 假评论），失败不影响审批。 */
    private void writeFallbackHistory(ReqRequirement requirement, String operator, String remark) {
        try {
            ReqHistory h = new ReqHistory();
            h.setRequirementId(requirement.getId());
            h.setAction("CALLBACK");
            h.setField("agent-dispatch");
            h.setRemark(remark);
            h.setOperator(operator);
            historyMapper.insert(h);
        } catch (Exception e) {
            log.warn("[FR-03-06] 回调失败留痕写入失败 req={} err={}",
                    requirement.getReqCode(), e.toString());
        }
    }
}

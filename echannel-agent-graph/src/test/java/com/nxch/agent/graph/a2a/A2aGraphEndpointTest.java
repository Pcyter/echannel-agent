package com.nxch.agent.graph.a2a;

import com.alibaba.cloud.ai.graph.checkpoint.savers.MemorySaver;
import com.nxch.agent.core.a2a.A2aProtocol;
import com.nxch.agent.core.a2a.A2aProtocol.A2aTask;
import com.nxch.agent.core.a2a.A2aProtocol.AgentCard;
import com.nxch.agent.core.a2a.A2aProtocol.JsonRpcRequest;
import com.nxch.agent.core.a2a.A2aProtocol.JsonRpcResponse;
import com.nxch.agent.graph.workflow.ApprovalWorkflowService;
import com.nxch.agent.graph.workflow.RequirementApprovalGraph;
import com.nxch.agent.graph.workflow.RequirementWorkflowTools;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Graph 工作流 A2A 1.0 契约与跨进程 HITL 恢复。
 */
class A2aGraphEndpointTest {

    private static class StubTools implements RequirementWorkflowTools {
        int persistCount;
        String lastReqCode;
        PersistCommand lastPersist;

        @Override
        public List<String> findSimilarRequirements(String title) {
            return List.of();
        }

        @Override
        public PersistedRequirement persistRequirement(PersistCommand command) {
            persistCount++;
            lastPersist = command;
            return new PersistedRequirement("REQ-" + command.workflowId());
        }

        @Override
        public ExistingRequirement precheckExisting(PrecheckCommand command) {
            lastReqCode = command.reqCode();
            return new ExistingRequirement("REQ-EXIST-" + command.reqCode(), command.reqCode(),
                    "REVIEWING", 2);
        }
    }

    private StubTools tools;
    private A2aGraphEndpoint endpoint;

    @BeforeEach
    void setUp() throws Exception {
        tools = new StubTools();
        ApprovalWorkflowService service = new ApprovalWorkflowService(
                new RequirementApprovalGraph(tools, MemorySaver.builder().build()),
                Duration.ofSeconds(30));
        endpoint = new A2aGraphEndpoint(service, "http://localhost:8085");
    }

    private JsonRpcResponse call(String method, Map<String, Object> params,
                                 String userId, String traceId, String allowedTools) {
        return endpoint.jsonRpc(
                new JsonRpcRequest(A2aProtocol.JSONRPC_VERSION, "req-1", method, params),
                userId, traceId, null, allowedTools).getBody();
    }

    @Test
    @DisplayName("AgentCard 声明 A2A 1.0 与审批工作流技能，且仅声明已实现的传输绑定")
    void agentCardDeclaresA2aVersion() {
        AgentCard card = endpoint.agentCard();

        assertThat(card.protocolVersion()).isEqualTo("1.0");
        // 仅 JSONRPC 绑定已实现；声明必须与实际可用端点一致（未实现的 HTTP+JSON 端点不得声明）
        assertThat(card.supportedInterfaces()).hasSize(1);
        assertThat(card.supportedInterfaces())
                .allSatisfy(i -> assertThat(i.protocolVersion()).isEqualTo("1.0"));
        assertThat(card.supportedInterfaces().get(0).protocolBinding()).isEqualTo("JSONRPC");
        // 声明的绑定必须存在对应的可调用端点（POST /a2a JSON-RPC handler）
        assertThat(card.supportedInterfaces().get(0).url()).isEqualTo("http://localhost:8085/a2a");
        assertThat(card.skills().get(0).id()).isEqualTo("requirement_approval_workflow");
    }

    @Test
    @DisplayName("单体形态：AgentCard 地址使用单体入口前缀地址")
    void agentCardUsesMonolithPublicBaseUrl() throws Exception {
        ApprovalWorkflowService monolithService = new ApprovalWorkflowService(
                new RequirementApprovalGraph(tools, MemorySaver.builder().build()),
                Duration.ofSeconds(30));
        A2aGraphEndpoint monolith = new A2aGraphEndpoint(monolithService, "http://localhost:8085",
                "http://localhost:8080/");

        assertThat(monolith.agentCard().supportedInterfaces().get(0).url())
                .isEqualTo("http://localhost:8080/api/graph/a2a");
    }

    @Test
    @DisplayName("A2A 提交透传 reviewer：审批人随请求参数一路带到落库命令")
    void submitCarriesReviewer() {
        call(A2aProtocol.METHOD_SEND_MESSAGE, Map.of(
                "action", "submit", "workflowId", "wf-a2a-reviewer",
                "title", "标题", "description", "描述", "priority", "P1", "reviewer", "reviewer-a2a"),
                "reporter-a2a", "trace-a2a", null);
        JsonRpcResponse approved = call(A2aProtocol.METHOD_SEND_MESSAGE, Map.of(
                "action", "decide", "workflowId", "wf-a2a-reviewer",
                "decision", "APPROVE", "opinion", ""),
                "reviewer-a2a", "trace-a2a-2", "rdmp_requirement_persist");

        assertThat(approved.error()).isNull();
        assertThat(tools.lastPersist.reviewer()).isEqualTo("reviewer-a2a");
        assertThat(tools.lastPersist.userId()).isEqualTo("reporter-a2a");
    }

    @Test
    @DisplayName("A2A 决策身份不匹配：拒绝、不恢复流程、零写入")
    void decideWithMismatchedIdentityIsRejected() {
        call(A2aProtocol.METHOD_SEND_MESSAGE, Map.of(
                "action", "submit", "workflowId", "wf-a2a-mismatch",
                "title", "标题", "description", "描述", "reviewer", "reviewer-a"),
                "reporter-a", "trace-1", null);

        JsonRpcResponse decided = call(A2aProtocol.METHOD_SEND_MESSAGE, Map.of(
                "action", "decide", "workflowId", "wf-a2a-mismatch",
                "decision", "APPROVE", "opinion", ""),
                "reviewer-b", "trace-2", "rdmp_requirement_persist");

        assertThat(decided.error()).isNull();
        A2aTask task = (A2aTask) decided.result();
        assertThat(task.status().state()).isEqualTo("input-required");
        assertThat(String.valueOf(task.metadata().get("failure"))).contains("审批人");
        assertThat(tools.persistCount).isZero();
    }

    @Test
    @DisplayName("跨进程 HITL：提交→等待审批→批准恢复→GetTask，仅落库一次")
    void hitlSubmitThenApproveThenGetTask() {
        JsonRpcResponse submitted = call(A2aProtocol.METHOD_SEND_MESSAGE, Map.of(
                "action", "submit", "workflowId", "wf-a2a-1",
                "title", "标题", "description", "描述", "priority", "P1", "reviewer", "user-1"),
                "user-1", "trace-1", null);
        assertThat(submitted.error()).isNull();
        A2aTask task = (A2aTask) submitted.result();
        assertThat(task.status().state()).isEqualTo("input-required");
        assertThat(tools.persistCount).isZero();

        JsonRpcResponse decided = call(A2aProtocol.METHOD_SEND_MESSAGE, Map.of(
                "action", "decide", "workflowId", "wf-a2a-1", "decision", "APPROVE"),
                "user-1", "trace-2", "rdmp_requirement_persist");
        assertThat(decided.error()).isNull();
        A2aTask resumed = (A2aTask) decided.result();
        assertThat(resumed.status().state()).isEqualTo("completed");
        assertThat(resumed.metadata()).containsEntry("requirementId", "REQ-wf-a2a-1");
        assertThat(tools.persistCount).isEqualTo(1);

        JsonRpcResponse fetched = call(A2aProtocol.METHOD_GET_TASK, Map.of("id", "wf-a2a-1"),
                "user-1", "trace-3", null);
        assertThat(fetched.error()).isNull();
        assertThat(((A2aTask) fetched.result()).status().state()).isEqualTo("completed");
        assertThat(tools.persistCount).isEqualTo(1);
    }

    @Test
    @DisplayName("mode=existing 提交走既有需求评审，不新建需求；缺目标编号则显式报参数错误")
    void existingModeSubmitReviewsTarget() {
        JsonRpcResponse missingTarget = call(A2aProtocol.METHOD_SEND_MESSAGE, Map.of(
                "action", "submit", "workflowId", "wf-a2a-existing-x", "mode", "existing"),
                "user-1", "trace-x", null);
        assertThat(missingTarget.error()).isNotNull();
        assertThat(missingTarget.error().code()).isEqualTo(A2aProtocol.ErrorCode.INVALID_PARAMS);

        JsonRpcResponse submitted = call(A2aProtocol.METHOD_SEND_MESSAGE, Map.of(
                "action", "submit", "workflowId", "wf-a2a-existing", "mode", "existing",
                "reqCode", "REQ-CODE-9", "priority", "P2"),
                "user-1", "trace-1", null);
        assertThat(submitted.error()).isNull();
        A2aTask task = (A2aTask) submitted.result();
        assertThat(task.status().state()).isEqualTo("input-required");
        assertThat(task.metadata()).containsEntry("reviewMode", "EXISTING");
        assertThat(task.metadata()).containsEntry("targetReqCode", "REQ-CODE-9");
        assertThat(tools.lastReqCode).isEqualTo("REQ-CODE-9");
        assertThat(tools.persistCount).isZero();
    }

    @Test
    @DisplayName("驳回终止流程且不落库（意见必填；空意见停留可重试）")
    void rejectTerminatesWithoutPersisting() {
        call(A2aProtocol.METHOD_SEND_MESSAGE, Map.of(
                "action", "submit", "workflowId", "wf-a2a-reject",
                "title", "标题", "description", "描述", "reviewer", "user-1"),
                "user-1", "trace-1", null);

        // 空意见驳回：不推进，仍停在中断点等待补充
        JsonRpcResponse blank = call(A2aProtocol.METHOD_SEND_MESSAGE, Map.of(
                "action", "decide", "workflowId", "wf-a2a-reject", "decision", "REJECT"),
                "user-1", "trace-2", null);
        assertThat(blank.error()).isNull();
        assertThat(((A2aTask) blank.result()).status().state()).isEqualTo("input-required");
        assertThat(tools.persistCount).isZero();

        // 带意见驳回：流转到已驳回，需求不落库
        JsonRpcResponse decided = call(A2aProtocol.METHOD_SEND_MESSAGE, Map.of(
                "action", "decide", "workflowId", "wf-a2a-reject",
                "decision", "REJECT", "opinion", "需求信息不足，无法立项"),
                "user-1", "trace-3", null);

        assertThat(decided.error()).isNull();
        assertThat(((A2aTask) decided.result()).status().state()).isEqualTo("completed");
        assertThat(tools.persistCount).isZero();
    }

    @Test
    @DisplayName("未授权写决策被拒且零写入")
    void unauthorizedWriteDecisionRejected() {
        call(A2aProtocol.METHOD_SEND_MESSAGE, Map.of(
                "action", "submit", "workflowId", "wf-a2a-deny",
                "title", "标题", "description", "描述", "reviewer", "user-1"),
                "user-1", "trace-1", null);

        JsonRpcResponse decided = call(A2aProtocol.METHOD_SEND_MESSAGE, Map.of(
                "action", "decide", "workflowId", "wf-a2a-deny", "decision", "APPROVE"),
                "user-1", "trace-2", "");

        assertThat(decided.error()).isNotNull();
        assertThat(decided.error().code()).isEqualTo(A2aProtocol.ErrorCode.UNAUTHORIZED);
        assertThat(decided.error().message()).contains("显式授权");
        assertThat(tools.persistCount).isZero();
    }

    @Test
    @DisplayName("不支持方法与协议版本返回明确错误且含追踪标识")
    void unsupportedMethodAndVersionReturnExplicitErrors() {
        JsonRpcResponse unknown = call("Nonexistent", Map.of(), "user-1", "trace-x", null);
        assertThat(unknown.error().code()).isEqualTo(A2aProtocol.ErrorCode.METHOD_NOT_FOUND);
        assertThat(unknown.error().traceId()).isEqualTo("trace-x");
        assertThat(unknown.error().message()).doesNotContain("Exception");

        JsonRpcResponse version = call(A2aProtocol.METHOD_SEND_MESSAGE,
                Map.of("protocolVersion", "0.3"), "user-1", "trace-y", null);
        assertThat(version.error().code()).isEqualTo(A2aProtocol.ErrorCode.UNSUPPORTED_PROTOCOL_VERSION);
        assertThat(version.error().message()).contains("1.0");
    }
}

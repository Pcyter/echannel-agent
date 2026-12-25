package com.nxch.agent.rdmp.mcp;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 以流程实例标识为幂等键的落库记录登记。
 *
 * <p>同一流程实例重复落库时复用首次结果，不产生第二条需求与审批记录；
 * 首次写入未成功时不登记，使后续重试仍可真正写入。</p>
 */
public class McpPersistIdempotency {

    /** 幂等记录。 */
    public record Record(String requirementId, String reqCode, String status) {
    }

    private final Map<String, Record> records = new ConcurrentHashMap<>();

    /**
     * 登记落库结果；若已存在则返回首次记录（不覆盖）。
     *
     * @return 首次登记的记录
     */
    public Record putIfAbsent(String workflowId, Record record) {
        if (workflowId == null || workflowId.isBlank()) {
            throw new IllegalArgumentException("流程实例标识不能为空");
        }
        return records.putIfAbsent(workflowId, record);
    }

    public Record find(String workflowId) {
        return workflowId == null ? null : records.get(workflowId);
    }

    public int size() {
        return records.size();
    }
}

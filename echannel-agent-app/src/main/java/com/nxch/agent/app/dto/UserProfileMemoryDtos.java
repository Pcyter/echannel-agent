package com.nxch.agent.app.dto;

import java.time.Instant;
import java.util.List;

/**
 * 当前用户长期画像记忆的 REST 视图。GET 与 DELETE 成功后返回同一结构，
 * 前端可直接用删除响应刷新面板，无需再次查询。
 */
public final class UserProfileMemoryDtos {

    private UserProfileMemoryDtos() {
    }

    public record SnapshotView(boolean enabled, boolean anonymous, List<FactView> facts,
                               Instant updatedAt) {
    }

    public record FactView(String field, String label, String value, Instant updatedAt) {
    }
}

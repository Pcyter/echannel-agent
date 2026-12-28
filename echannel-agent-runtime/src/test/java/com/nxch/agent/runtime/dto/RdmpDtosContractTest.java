package com.nxch.agent.runtime.dto;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * rdmp → runtime 契约一致性：用 rdmp 实际吐出的需求 JSON 反序列化镜像 DTO，
 * 断言字段名与时间类型都与上游一致（此前 runtime 把 createdAt/updatedAt 写成 String，已漂移）。
 */
class RdmpDtosContractTest {

    /** 取自 rdmp RequirementView 的序列化形状：时间字段为 ISO-8601 字符串。 */
    private static final String RDMP_VIEW_JSON = """
            {
              "id": 263,
              "reqCode": "REQ-20261227-0066",
              "title": "登录失败重试",
              "description": "登录失败后可重试三次",
              "type": "FEATURE",
              "priority": "P2",
              "status": "DRAFT",
              "owner": "alice",
              "reporter": "anonymous",
              "reviewer": "reviewer-1",
              "expectDate": "2027-01-05",
              "acceptDate": null,
              "version": 1,
              "createdBy": "anonymous",
              "updatedBy": "anonymous",
              "createdAt": "2026-12-27T10:15:30",
              "updatedAt": "2026-12-27T11:00:00"
            }
            """;

    private static ObjectMapper mapper() {
        return new ObjectMapper()
                .registerModule(new JavaTimeModule())
                .disable(DeserializationFeature.ADJUST_DATES_TO_CONTEXT_TIME_ZONE);
    }

    @Test
    @DisplayName("rdmp 视图 JSON 可直接反序列化为镜像 RequirementView")
    void deserializesRdmpViewJson() throws Exception {
        RdmpDtos.RequirementView view = mapper().readValue(RDMP_VIEW_JSON, RdmpDtos.RequirementView.class);

        assertThat(view.id()).isEqualTo(263L);
        assertThat(view.reqCode()).isEqualTo("REQ-20261227-0066");
        assertThat(view.status()).isEqualTo("DRAFT");
        assertThat(view.reviewer()).isEqualTo("reviewer-1");
        assertThat(view.version()).isEqualTo(1);
        assertThat(view.expectDate()).hasToString("2027-01-05");
        assertThat(view.acceptDate()).isNull();
        assertThat(view.createdAt()).isEqualTo(LocalDateTime.of(2026, 12, 27, 10, 15, 30));
        assertThat(view.updatedAt()).isEqualTo(LocalDateTime.of(2026, 12, 27, 11, 0));
    }

    @Test
    @DisplayName("镜像视图与 rdmp 的字段集合一致，不多不少")
    void fieldNamesMatchRdmp() throws Exception {
        java.util.Set<String> upstream = java.util.Set.of(
                "id", "reqCode", "title", "description", "type", "priority", "status", "owner",
                "reporter", "reviewer", "expectDate", "acceptDate", "version", "createdBy",
                "updatedBy", "createdAt", "updatedAt");

        java.util.Set<String> mirrored = new java.util.LinkedHashSet<>();
        for (var component : RdmpDtos.RequirementView.class.getRecordComponents()) {
            mirrored.add(component.getName());
        }

        assertThat(mirrored).containsExactlyInAnyOrderElementsOf(upstream);
    }
}

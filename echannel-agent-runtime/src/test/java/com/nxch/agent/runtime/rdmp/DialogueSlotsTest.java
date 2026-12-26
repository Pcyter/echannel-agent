package com.nxch.agent.runtime.rdmp;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class DialogueSlotsTest {

    private static final String CREATE = "rdmp_requirement_create";
    private static final String APPROVE = "rdmp_requirement_approve";

    @Test
    void jsonRoundTripPreservesScopesSourcesAndActiveTool() {
        DialogueSlots slots = DialogueSlots.empty()
                .withTool(CREATE)
                .withField(CREATE, "title", "登录失败重试", DialogueSlots.SOURCE_USER)
                .withField(CREATE, "priority", "P1", DialogueSlots.SOURCE_USER);

        DialogueSlots restored = DialogueSlots.fromJson(slots.toJson());

        assertThat(restored.activeTool()).isEqualTo(CREATE);
        assertThat(restored.value(CREATE, "title")).isEqualTo("登录失败重试");
        assertThat(restored.value(CREATE, "priority")).isEqualTo("P1");
        assertThat(restored.source(CREATE, "priority")).isEqualTo(DialogueSlots.SOURCE_USER);
        assertThat(restored.toJson()).contains("\"v\":2").contains("scopes");
    }

    @Test
    void laterValueOverridesEarlierValue() {
        DialogueSlots slots = DialogueSlots.empty()
                .withField(CREATE, "title", "登录失败", DialogueSlots.SOURCE_USER)
                .withField(CREATE, "title", "登录失败重试", DialogueSlots.SOURCE_USER);

        assertThat(slots.value(CREATE, "title")).isEqualTo("登录失败重试");
        assertThat(slots.source(CREATE, "title")).isEqualTo(DialogueSlots.SOURCE_USER);
    }

    @Test
    void v1FlatJsonIsReadIntoLegacyToolScope() {
        // v1 扁平结构：fields 归入旧 tool 对应的域，写回为 v2
        String v1 = "{\"tool\":\"rdmp_requirement_create\",\"fields\":{\"title\":\"登录失败重试\"},"
                + "\"sources\":{\"title\":\"user\"},\"missingFields\":[\"description\"]}";

        DialogueSlots restored = DialogueSlots.fromJson(v1);

        assertThat(restored.activeTool()).isEqualTo(CREATE);
        assertThat(restored.value(CREATE, "title")).isEqualTo("登录失败重试");
        assertThat(restored.source(CREATE, "title")).isEqualTo(DialogueSlots.SOURCE_USER);
        // 写回为 v2，不丢字段
        DialogueSlots reread = DialogueSlots.fromJson(restored.toJson());
        assertThat(reread.value(CREATE, "title")).isEqualTo("登录失败重试");
    }

    @Test
    void v1JsonWithoutToolIsDropped() {
        String v1 = "{\"tool\":null,\"fields\":{\"title\":\"登录失败重试\"},\"sources\":{},\"missingFields\":[]}";
        assertThat(DialogueSlots.fromJson(v1)).isEqualTo(DialogueSlots.empty());
        assertThat(DialogueSlots.fromJson(null)).isEqualTo(DialogueSlots.empty());
        assertThat(DialogueSlots.fromJson("not json")).isEqualTo(DialogueSlots.empty());
    }

    @Test
    void fieldsAreScopedPerToolAndNotInheritedAcrossTurns() {
        // 查询轮的关键词/优先级不进审批域（任务 1.2 断言）
        DialogueSlots slots = DialogueSlots.empty()
                .withField("rdmp_requirement_query", "keyword", "REQ-20261225-0003", DialogueSlots.SOURCE_USER)
                .withField("rdmp_requirement_query", "priority", "P1", DialogueSlots.SOURCE_USER)
                .withTool(APPROVE);

        assertThat(slots.value(APPROVE, "keyword")).isNull();
        assertThat(slots.value(APPROVE, "priority")).isNull();
        assertThat(slots.scope("rdmp_requirement_query").fields()).containsKey("keyword");
    }

    @Test
    void internalParamsNeverEnterSlotsOrSummary() {
        // page/size/version 等内部参数永不入槽（任务 1.3 断言）
        DialogueSlots slots = DialogueSlots.empty()
                .withField(APPROVE, "page", "1", DialogueSlots.SOURCE_USER)
                .withField(APPROVE, "size", "20", DialogueSlots.SOURCE_USER)
                .withField(APPROVE, "version", "3", DialogueSlots.SOURCE_USER)
                .withField(APPROVE, "remark", "同意执行", DialogueSlots.SOURCE_USER);

        assertThat(slots.scope(APPROVE).fields()).containsOnlyKeys("remark");
        assertThat(String.join("、", slots.factTexts(APPROVE))).doesNotContain("页码", "每页条数", "版本");
    }

    @Test
    void lastCallSnapshotRecordsToolArguments() {
        DialogueSlots slots = DialogueSlots.empty()
                .withLastCall(APPROVE, Map.of("id", 7L, "remark", "同意"));

        assertThat(slots.lastCall()).containsEntry("id", "7").containsEntry("remark", "同意");
        assertThat(slots.activeTool()).isEqualTo(APPROVE);
        // lastCall 是内部快照，不进用户可见摘要
        assertThat(slots.factTexts(APPROVE)).isEmpty();
    }

    @Test
    void sessionsAreIsolatedByOwningTheirOwnSnapshot() {
        DialogueSlots sessionA = DialogueSlots.empty()
                .withField(CREATE, "title", "登录失败重试", DialogueSlots.SOURCE_USER);
        DialogueSlots sessionB = DialogueSlots.fromJson(sessionA.toJson());
        DialogueSlots changed = sessionB.withField(CREATE, "title", "另一个需求", DialogueSlots.SOURCE_USER);

        assertThat(sessionA.value(CREATE, "title")).isEqualTo("登录失败重试");
        assertThat(changed.value(CREATE, "title")).isEqualTo("另一个需求");
    }

    @Test
    void inferredFieldsAreMarkedInFactTexts() {
        DialogueSlots slots = DialogueSlots.empty()
                .withField("rdmp_requirement_query", "priority", "P1", DialogueSlots.SOURCE_INFERRED);

        List<String> facts = slots.factTexts("rdmp_requirement_query");
        assertThat(facts).singleElement().asString().contains("我理解").contains("P1");
    }
}

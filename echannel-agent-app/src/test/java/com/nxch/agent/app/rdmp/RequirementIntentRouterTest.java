package com.nxch.agent.app.rdmp;

import com.nxch.agent.app.rdmp.RequirementIntent.Kind;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class RequirementIntentRouterTest {

    private final RequirementIntentRouter router = new RequirementIntentRouter();

    @Test
    void detectsCreateWithSlots() {
        RequirementIntent i = router.parse("新增需求 标题:登录失败重试 优先级=P1");
        assertThat(i.kind()).isEqualTo(Kind.CREATE);
        assertThat(i.get("title")).isEqualTo("登录失败重试");
        assertThat(i.get("priority")).isEqualTo("P1");
    }

    @Test
    void projectIdAliasIsNoLongerRecognised() {
        // 项目维度已下线：旧写法里的「项目」不再映射成 projectId 槽位
        RequirementIntent i = router.parse("新增需求 项目=1 标题:登录失败重试");
        assertThat(i.get("projectId")).isNull();
        assertThat(i.get("title")).isEqualTo("登录失败重试");
    }

    @Test
    void detectsApproveWithBareId() {
        RequirementIntent i = router.parse("审批需求 3 备注:同意");
        assertThat(i.kind()).isEqualTo(Kind.APPROVE);
        assertThat(i.get("id")).isEqualTo("3");
        assertThat(i.get("remark")).isEqualTo("同意");
    }

    @Test
    void detectsQueryWithFilters() {
        RequirementIntent i = router.parse("查询需求 状态=DRAFT 每页=500");
        assertThat(i.kind()).isEqualTo(Kind.QUERY);
        assertThat(i.get("status")).isEqualTo("DRAFT");
        assertThat(i.get("size")).isEqualTo("500");
    }

    @Test
    void nonRequirementInputIsNone() {
        assertThat(router.parse("分析最近10分钟认证失败的原因").kind()).isEqualTo(Kind.NONE);
        assertThat(router.parse(null).kind()).isEqualTo(Kind.NONE);
        assertThat(router.parse("新建一个需求").kind()).isEqualTo(Kind.CREATE);
    }
}

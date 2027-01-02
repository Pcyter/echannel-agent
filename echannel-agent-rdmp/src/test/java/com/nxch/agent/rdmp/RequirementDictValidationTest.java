package com.nxch.agent.rdmp;

import com.nxch.agent.common.auth.AuthContext;
import com.nxch.agent.rdmp.entity.ReqHistory;
import com.nxch.agent.rdmp.entity.ReqRequirement;
import com.nxch.agent.rdmp.mapper.ReqHistoryMapper;
import com.nxch.agent.rdmp.mapper.ReqRequirementMapper;
import com.nxch.agent.rdmp.mapper.SysDictItemMapper;
import com.nxch.agent.rdmp.service.BizException;
import com.nxch.agent.rdmp.service.CodeSeqGenerator;
import com.nxch.agent.rdmp.service.RequirementService;
import com.nxch.agent.common.trace.TraceContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 编辑需求的字典编码校验回归（add-comments-and-logging 批 0）。
 *
 * <p>背景：该方法里的 {@code REQ_TYPE} 校验语句曾被同行行注释吞掉，导致编辑时改类型不再校验字典，
 * 非法编码可直接落库。用例锁定三条边界：变更即校验、未变更不校验、合法变更照常留痕。</p>
 */
class RequirementDictValidationTest {

    private final ReqRequirementMapper requirementMapper = mock(ReqRequirementMapper.class);
    private final ReqHistoryMapper historyMapper = mock(ReqHistoryMapper.class);
    private final SysDictItemMapper dictItemMapper = mock(SysDictItemMapper.class);
    private final CodeSeqGenerator codeSeqGenerator = mock(CodeSeqGenerator.class);
    private final RequirementService service = new RequirementService(
            requirementMapper, historyMapper, dictItemMapper, codeSeqGenerator);

    @BeforeEach
    void setUp() {
        AuthContext.set(new AuthContext.Principal(1L, null, "rxw", "USER", false, false));
    }

    @AfterEach
    void clearTrace() {
        AuthContext.clear();
        TraceContext.clear();
    }

    private static ReqRequirement draft(String type) {
        ReqRequirement r = new ReqRequirement();
        r.setId(7L);
        r.setReqCode("REQ-20261226-0007");
        r.setTitle("门户改造");
        r.setType(type);
        r.setStatus("DRAFT");
        r.setReporter("rxw");
        r.setVersion(1);
        return r;
    }

    @Test
    void 编辑改为非法类型返回1006且不落库不写历史() {
        when(requirementMapper.selectOneById(7L)).thenReturn(draft("FUNC"));
        // REQ_TYPE 下不存在该编码
        when(dictItemMapper.selectCountByQuery(any())).thenReturn(0L);

        assertThatThrownBy(() -> service.update(7L, 1, null, null, "NOT_A_TYPE", null, null, null, null))
                .isInstanceOf(BizException.class)
                .satisfies(e -> assertThat(((BizException) e).getCode()).isEqualTo(1006));

        verify(requirementMapper, never()).update(any(ReqRequirement.class));
        verifyNoInteractions(historyMapper);
    }

    @Test
    void 存量类型已停用但不阻断改标题() {
        ReqRequirement existing = draft("RETIRED_TYPE");
        when(requirementMapper.selectOneById(7L)).thenReturn(existing);
        when(dictItemMapper.selectCountByQuery(any())).thenReturn(0L); // 该类型字典项已停用
        when(requirementMapper.update(any(ReqRequirement.class))).thenReturn(1);

        ReqRequirement updated = service.update(7L, 1, "门户改造二期", null, null, null, null, null, null);

        assertThat(updated.getTitle()).isEqualTo("门户改造二期");
        assertThat(updated.getType()).isEqualTo("RETIRED_TYPE");
        ArgumentCaptor<ReqHistory> captor = ArgumentCaptor.forClass(ReqHistory.class);
        verify(historyMapper, times(1)).insert(captor.capture());
        assertThat(captor.getValue().getAction()).isEqualTo("UPDATE");
        assertThat(captor.getValue().getField()).isEqualTo("title");
    }

    @Test
    void 合法变更类型后递增版本并写type历史() {
        ReqRequirement existing = draft("FUNC");
        ReqRequirement refreshed = draft("FEAT");
        refreshed.setVersion(2); // 模拟 DB 侧 @Column(version=true) 自增后的回查结果
        when(requirementMapper.selectOneById(7L)).thenReturn(existing, refreshed);
        when(dictItemMapper.selectCountByQuery(any())).thenReturn(1L); // FEAT 在 REQ_TYPE 下启用
        when(requirementMapper.update(any(ReqRequirement.class))).thenReturn(1);

        ReqRequirement updated = service.update(7L, 1, null, null, "FEAT", null, null, null, null);

        assertThat(updated.getType()).isEqualTo("FEAT");
        assertThat(updated.getVersion()).isEqualTo(2);
        ArgumentCaptor<ReqHistory> captor = ArgumentCaptor.forClass(ReqHistory.class);
        verify(historyMapper).insert(captor.capture());
        ReqHistory written = captor.getValue();
        assertThat(written.getAction()).isEqualTo("UPDATE");
        assertThat(written.getField()).isEqualTo("type");
        assertThat(written.getOldValue()).isEqualTo("FUNC");
        assertThat(written.getNewValue()).isEqualTo("FEAT");
        assertThat(written.getOperator()).isEqualTo("rxw");
    }
}

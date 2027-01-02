package com.nxch.agent.rdmp;

import com.nxch.agent.common.auth.AuthContext;
import com.nxch.agent.rdmp.entity.ReqHistory;
import com.nxch.agent.rdmp.entity.ReqRequirement;
import com.nxch.agent.rdmp.mapper.ReqHistoryMapper;
import com.nxch.agent.rdmp.mapper.ReqRequirementMapper;
import com.nxch.agent.rdmp.mapper.SysDictItemMapper;
import com.nxch.agent.rdmp.service.CodeSeqGenerator;
import com.nxch.agent.rdmp.service.RequirementService;
import com.nxch.agent.common.trace.TraceContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 审批通过只做本地流转：不回调 app、不写 CALLBACK 历史（P3 任务包下线后的行为）。
 */
class RequirementApprovalWithoutCallbackTest {

    private final ReqRequirementMapper requirementMapper = mock(ReqRequirementMapper.class);
    private final ReqHistoryMapper historyMapper = mock(ReqHistoryMapper.class);
    private final SysDictItemMapper dictItemMapper = mock(SysDictItemMapper.class);
    private final CodeSeqGenerator codeSeqGenerator = mock(CodeSeqGenerator.class);
    private final RequirementService service = new RequirementService(
            requirementMapper, historyMapper, dictItemMapper, codeSeqGenerator);

    @AfterEach
    void clearTrace() {
        AuthContext.clear();
        TraceContext.clear();
    }

    @Test
    void 审批通过只写TRANSITION历史() {
        AuthContext.set(new AuthContext.Principal(1L, null, "reviewer-a", "USER", false, false));
        ReqRequirement reviewing = new ReqRequirement();
        reviewing.setId(1L);
        reviewing.setReqCode("REQ-20261223-0001");
        reviewing.setStatus("REVIEWING");
        reviewing.setReporter("reporter-b");
        reviewing.setReviewer("reviewer-a");
        reviewing.setVersion(3);
        when(requirementMapper.selectOneById(1L)).thenReturn(reviewing);
        when(requirementMapper.update(any(ReqRequirement.class))).thenReturn(1);

        ReqRequirement approved = service.transition(1L, "approve", "评审通过", 3);

        assertThat(approved.getStatus()).isEqualTo("SCHEDULED");
        ArgumentCaptor<ReqHistory> captor = ArgumentCaptor.forClass(ReqHistory.class);
        verify(historyMapper).insert(captor.capture());
        ReqHistory written = captor.getValue();
        assertThat(written.getAction()).isEqualTo("TRANSITION");
        assertThat(written.getOldValue()).isEqualTo("REVIEWING");
        assertThat(written.getNewValue()).isEqualTo("SCHEDULED");
        assertThat(written.getOperator()).isEqualTo("reviewer-a");
    }
}

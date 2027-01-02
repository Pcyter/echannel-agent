package com.nxch.agent.rdmp;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.nxch.agent.common.auth.AuthContext;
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
import org.slf4j.LoggerFactory;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 业务日志契约测试（add-comments-and-logging 批 1）。
 *
 * <p>用 logback {@link ListAppender} 直接断言日志事件：流转成功必须留下含 reqCode/from/to 的 INFO，
 * 非审批人拒绝必须留下含 reviewer/operator 的 WARN。日志字段被改名或删除时用例即红，
 * 而不是等线上排障才发现日志不可用。</p>
 */
class RequirementLogTest {

    private final ReqRequirementMapper requirementMapper = mock(ReqRequirementMapper.class);
    private final ReqHistoryMapper historyMapper = mock(ReqHistoryMapper.class);
    private final SysDictItemMapper dictItemMapper = mock(SysDictItemMapper.class);
    private final CodeSeqGenerator codeSeqGenerator = mock(CodeSeqGenerator.class);
    private final RequirementService service = new RequirementService(
            requirementMapper, historyMapper, dictItemMapper, codeSeqGenerator);

    // 例外说明（add-gateway-observability）：需以 ch.qos.logback.classic.Logger 具体类型挂 ListAppender
    // 并断言日志字段，SLF4J 门面（@Slf4j 产物）不具备 addAppender 能力，故保留 LoggerFactory。
    private final Logger serviceLogger = (Logger) LoggerFactory.getLogger(RequirementService.class);
    private final ListAppender<ILoggingEvent> appender = new ListAppender<>();

    @BeforeEach
    void attach() {
        AuthContext.set(new AuthContext.Principal(1L, null, "reviewer-a", "USER", false, false));
        appender.start();
        serviceLogger.addAppender(appender);
    }

    @AfterEach
    void detach() {
        serviceLogger.detachAppender(appender);
        appender.stop();
        AuthContext.clear();
        TraceContext.clear();
    }

    private static ReqRequirement reviewing() {
        ReqRequirement r = new ReqRequirement();
        r.setId(1L);
        r.setReqCode("REQ-20261226-0001");
        r.setStatus("REVIEWING");
        r.setReporter("reporter-b");
        r.setReviewer("reviewer-a");
        r.setVersion(3);
        return r;
    }

    @Test
    void 流转成功留下含编号与前后状态的INFO() {
        when(requirementMapper.selectOneById(1L)).thenReturn(reviewing());
        when(requirementMapper.update(any(ReqRequirement.class))).thenReturn(1);

        service.transition(1L, "approve", "评审通过", 3);

        String line = lastMessage(Level.INFO, "requirement.transition");
        assertThat(line)
                .contains("reqCode=REQ-20261226-0001")
                .contains("action=approve")
                .contains("from=REVIEWING")
                .contains("to=SCHEDULED")
                .contains("costMs=");
    }

    @Test
    void 非审批人拒绝留下WARN() {
        when(requirementMapper.selectOneById(1L)).thenReturn(reviewing());
        AuthContext.set(new AuthContext.Principal(2L, null, "someone-else", "USER", false, false));

        assertThatThrownBy(() -> service.transition(1L, "approve", null, 3))
                .isInstanceOf(BizException.class)
                .satisfies(e -> assertThat(((BizException) e).getCode()).isEqualTo(1008));

        String line = lastMessage(Level.WARN, "requirement.transition");
        assertThat(line)
                .contains("非审批人拒绝")
                .contains("reviewer=reviewer-a")
                .contains("operator=someone-else");
    }

    private String lastMessage(Level level, String event) {
        List<ILoggingEvent> hits = appender.list.stream()
                .filter(e -> e.getLevel() == level && e.getFormattedMessage().startsWith(event))
                .toList();
        assertThat(hits).as("期望存在 %s 级事件 %s", level, event).isNotEmpty();
        return hits.get(hits.size() - 1).getFormattedMessage();
    }
}

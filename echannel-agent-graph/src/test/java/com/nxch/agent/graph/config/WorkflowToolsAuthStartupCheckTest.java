package com.nxch.agent.graph.config;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

import static org.assertj.core.api.Assertions.assertThat;

class WorkflowToolsAuthStartupCheckTest {

    private final Logger logger = (Logger) LoggerFactory.getLogger(WorkflowToolsAuthStartupCheck.class);
    private final ListAppender<ILoggingEvent> appender = new ListAppender<>();

    @BeforeEach
    void attach() {
        appender.start();
        logger.addAppender(appender);
    }

    @AfterEach
    void detach() {
        logger.detachAppender(appender);
    }

    private static RequirementWorkflowToolsProperties properties(String token) {
        return new RequirementWorkflowToolsProperties("rdmp", "http://localhost:8084", 5000L,
                "workflow-agent", "submit-review", token);
    }

    @Test
    void emptyTokenWarnsAboutWorkflowAccessAndStillStarts() {
        new WorkflowToolsAuthStartupCheck(properties("")).run(null);

        assertThat(appender.list).hasSize(1);
        ILoggingEvent event = appender.list.get(0);
        assertThat(event.getLevel()).isEqualTo(Level.WARN);
        assertThat(event.getFormattedMessage())
                .contains("WORKFLOW_TOOLS_RDMP_INTERNAL_TOKEN")
                .contains("需求工作流")
                .contains("1013");
    }

    @Test
    void configuredTokenIsNotLogged() {
        new WorkflowToolsAuthStartupCheck(properties("graph-secret-value")).run(null);

        assertThat(appender.list).hasSize(1);
        ILoggingEvent event = appender.list.get(0);
        assertThat(event.getLevel()).isEqualTo(Level.INFO);
        assertThat(event.getFormattedMessage()).contains("已配置");
        assertThat(event.getFormattedMessage()).doesNotContain("graph-secret-value");
    }
}

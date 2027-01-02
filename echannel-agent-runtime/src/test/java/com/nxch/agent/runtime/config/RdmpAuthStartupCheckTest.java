package com.nxch.agent.runtime.config;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

import static org.assertj.core.api.Assertions.assertThat;

class RdmpAuthStartupCheckTest {

    private final Logger logger = (Logger) LoggerFactory.getLogger(RdmpAuthStartupCheck.class);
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

    @Test
    void emptyTokenWarnsAboutRequirementToolsButStillStarts() {
        RdmpProperties properties = new RdmpProperties();
        properties.setInternalToken("");

        new RdmpAuthStartupCheck(properties).run(null);

        assertThat(appender.list).hasSize(1);
        ILoggingEvent event = appender.list.get(0);
        assertThat(event.getLevel()).isEqualTo(Level.WARN);
        assertThat(event.getFormattedMessage())
                .contains("RDMP_INTERNAL_TOKEN")
                .contains("需求查询与写入")
                .contains("1013");
    }

    @Test
    void configuredTokenIsNotLogged() {
        RdmpProperties properties = new RdmpProperties();
        properties.setInternalToken("runtime-secret-value");

        new RdmpAuthStartupCheck(properties).run(null);

        assertThat(appender.list).hasSize(1);
        ILoggingEvent event = appender.list.get(0);
        assertThat(event.getLevel()).isEqualTo(Level.INFO);
        assertThat(event.getFormattedMessage()).contains("已配置");
        assertThat(event.getFormattedMessage()).doesNotContain("runtime-secret-value");
    }
}

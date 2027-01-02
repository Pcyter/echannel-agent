package com.nxch.agent.rdmp.auth;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.nxch.agent.rdmp.config.AuthProperties;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

import static org.assertj.core.api.Assertions.assertThat;

class InternalAuthStartupCheckTest {

    private final Logger logger = (Logger) LoggerFactory.getLogger(InternalAuthStartupCheck.class);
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
    void emptyTokenWarnsAndDoesNotBlockStartup() {
        AuthProperties properties = new AuthProperties();
        properties.setInternalToken("");

        new InternalAuthStartupCheck(properties).run(null);

        assertThat(appender.list).hasSize(1);
        ILoggingEvent event = appender.list.get(0);
        assertThat(event.getLevel()).isEqualTo(Level.WARN);
        assertThat(event.getFormattedMessage())
                .contains("RDMP_INTERNAL_TOKEN")
                .contains("1013")
                .contains("内部服务通道已关闭");
    }

    @Test
    void configuredTokenLogsOnlyConfiguredFlag() {
        AuthProperties properties = new AuthProperties();
        properties.setInternalToken("super-secret-internal-token");

        new InternalAuthStartupCheck(properties).run(null);

        assertThat(appender.list).hasSize(1);
        ILoggingEvent event = appender.list.get(0);
        assertThat(event.getLevel()).isEqualTo(Level.INFO);
        assertThat(event.getFormattedMessage()).contains("已配置");
        assertThat(event.getFormattedMessage()).doesNotContain("super-secret-internal-token");
    }
}

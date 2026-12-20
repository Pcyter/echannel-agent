package com.nxch.agent.config.log;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.spi.ILoggingEvent;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class MaskingMessageConverterTest {

    private final MaskingMessageConverter converter = new MaskingMessageConverter();

    private String convert(Level level, String message) {
        ILoggingEvent event = mock(ILoggingEvent.class);
        when(event.getLevel()).thenReturn(level);
        when(event.getFormattedMessage()).thenReturn(message);
        return converter.convert(event);
    }

    @Test
    void debugIsNotMasked() {
        String raw = "姓名：张三丰 手机 13812345678 身份证 640102199001011234";
        assertThat(convert(Level.DEBUG, raw)).isEqualTo(raw);
    }

    @Test
    void traceIsNotMasked() {
        String raw = "姓名：张三丰 手机 13812345678";
        assertThat(convert(Level.TRACE, raw)).isEqualTo(raw);
    }

    @Test
    void infoIsMasked() {
        String out = convert(Level.INFO, "姓名：张三丰 手机 13812345678");
        assertThat(out).doesNotContain("张三丰", "13812345678");
    }

    @Test
    void warnIsMasked() {
        String out = convert(Level.WARN, "地址：宁夏银川市金凤区北京中路 身份证 640102199001011234");
        assertThat(out).doesNotContain("宁夏银川市金凤区", "640102199001011234");
    }

    @Test
    void errorIsMasked() {
        String out = convert(Level.ERROR, "用户 13812345678 请求失败");
        assertThat(out).doesNotContain("13812345678");
    }
}

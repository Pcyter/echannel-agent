package com.nxch.agent.config.log;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.pattern.MessageConverter;
import ch.qos.logback.classic.spi.ILoggingEvent;

/**
 * 日志脱敏 converter：按事件级别决定是否脱敏。
 *
 * <ul>
 *   <li>DEBUG / TRACE：原样输出，不脱敏（便于开发排查）</li>
 *   <li>INFO / WARN / ERROR：对姓名、地址、号码、身份证脱敏</li>
 * </ul>
 *
 * <p>在 logback-common.xml 中通过 {@code %mask} 引用，作用于所有服务的 CONSOLE 与 FILE appender。</p>
 */
public class MaskingMessageConverter extends MessageConverter {

    @Override
    public String convert(ILoggingEvent event) {
        String message = event.getFormattedMessage();
        if (message == null || message.isEmpty()) {
            return message;
        }
        Level level = event.getLevel();
        boolean noMask = level == Level.DEBUG || level == Level.TRACE;
        return noMask ? message : LogMasker.mask(message);
    }
}

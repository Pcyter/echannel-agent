package com.nxch.agent.runtime.profile;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.nxch.agent.core.guard.DefaultMasker;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;

import java.util.List;
import java.util.Optional;
import java.util.function.UnaryOperator;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** 画像日志只允许动作、字段、结果、匿名状态与异常类型，不记录正文或原始 userId。 */
class ProfileMemoryLogPrivacyTest {

    @SuppressWarnings("unchecked")
    @Test
    void saveRejectAndFailureLogsNeverContainProfileValueOrRawUserId() {
        InMemoryUserProfileMemoryStore store = new InMemoryUserProfileMemoryStore();
        ObjectProvider<UserProfileMemoryStore> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(store);
        ProfileMemoryService service = new ProfileMemoryService(new ProfileMemoryProperties(), provider,
                new ProfileMemoryCommandParser(), new ProfileSensitiveGuard(new DefaultMasker()));
        Logger logger = (Logger) LoggerFactory.getLogger(ProfileMemoryService.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        String secret = "职业暗号-需求分析师-7F3A";
        try {
            service.handleTurn("alice-private-user", "记住我的职业是" + secret);
            service.handleTurn("alice-private-user", "记住我的工作背景是13800138000");

            UserProfileMemoryStore failing = new UserProfileMemoryStore() {
                @Override
                public Optional<UserProfileMemory> load(String userId) {
                    throw new IllegalStateException(secret);
                }

                @Override
                public void save(String userId, UserProfileMemory memory) {
                    throw new IllegalStateException(secret);
                }

                @Override
                public void delete(String userId) {
                    throw new IllegalStateException(secret);
                }

                @Override
                public UserProfileMemory merge(String userId,
                                               UnaryOperator<UserProfileMemory> operation) {
                    throw new IllegalStateException(secret);
                }

                @Override
                public String type() {
                    return "failing";
                }
            };
            when(provider.getIfAvailable()).thenReturn(failing);
            service.handleTurn("alice-private-user", "记住我的职业是架构师");
            service.loadForRead("alice-private-user");

            List<String> messages = appender.list.stream()
                    .map(ILoggingEvent::getFormattedMessage)
                    .toList();
            assertThat(messages).isNotEmpty();
            assertThat(messages).allSatisfy(message -> assertThat(message)
                    .doesNotContain(secret, "13800138000", "alice-private-user", "需求分析师", "架构师")
                    .doesNotContain("stackTrace"));
            assertThat(messages).anyMatch(message -> message.contains("action=SAVED"));
            assertThat(messages).anyMatch(message -> message.contains("result=rejected"));
            assertThat(messages).anyMatch(message -> message.contains("result=store_failed"));
        } finally {
            logger.detachAppender(appender);
            appender.stop();
        }
    }
}

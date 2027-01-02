package com.nxch.agent.runtime.profile;

import com.nxch.agent.core.guard.DefaultMasker;
import com.nxch.agent.core.session.InMemorySessionStore;
import com.nxch.agent.core.session.SessionData;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 跨会话生命周期验收（persist-user-profile-memory 5.1/5.2/5.3）：
 * 画像按 userId 生效，与 sessionId、会话删除及会话 TTL 无关。
 */
class ProfileMemoryLifecycleTest {

    private final InMemoryUserProfileMemoryStore store = new InMemoryUserProfileMemoryStore();

    @SuppressWarnings("unchecked")
    private ProfileMemoryService service() {
        ObjectProvider<UserProfileMemoryStore> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(store);
        return new ProfileMemoryService(new ProfileMemoryProperties(), provider,
                new ProfileMemoryCommandParser(), new ProfileSensitiveGuard(new DefaultMasker()));
    }

    @Test
    void profilePersistsAcrossSessionIdsS1S2S3() {
        ProfileMemoryService service = service();
        service.handleTurn("alice", "记住我的职业是需求分析师");

        ProfileMemoryService.TurnResult s2 = service.handleTurn("alice", "你都记得我什么");
        assertThat(s2.replyText()).contains("职业", "需求分析师");
        ProfileMemoryService.TurnResult s3 = service.handleTurn("alice", "我的职业是什么");
        assertThat(s3.replyText()).contains("需求分析师");
        assertThat(service.loadForRead("alice").facts()).containsKey("occupation");
    }

    @Test
    void usersShareSessionIdWithoutCrossover() {
        ProfileMemoryService service = service();
        service.handleTurn("alice", "记住我的职业是需求分析师");
        service.handleTurn("bob", "记住我的职业是测试工程师");

        assertThat(service.snapshot("alice").facts())
                .singleElement().satisfies(f -> assertThat(f.value()).isEqualTo("需求分析师"));
        assertThat(service.snapshot("bob").facts())
                .singleElement().satisfies(f -> assertThat(f.value()).isEqualTo("测试工程师"));

        service.handleTurn("bob", "忘记我的职业");
        assertThat(service.loadForRead("alice").facts()).containsKey("occupation");
        assertThat(service.loadForRead("bob").facts()).isEmpty();
    }

    @Test
    void sessionDeletionAndExpiryDoNotAffectProfile() throws InterruptedException {
        ProfileMemoryService service = service();
        service.handleTurn("alice", "记住我的职业是需求分析师");

        InMemorySessionStore sessionStore = new InMemorySessionStore(60);
        sessionStore.save("alice", SessionData.empty("s1"));
        assertThat(sessionStore.load("alice", "s1")).isPresent();

        sessionStore.delete("alice", "s1");
        assertThat(sessionStore.load("alice", "s1")).isEmpty();
        assertThat(service.loadForRead("alice").facts()).containsKey("occupation");

        InMemorySessionStore expiringSessions = new InMemorySessionStore(0);
        expiringSessions.save("alice", SessionData.empty("s2"));
        Thread.sleep(5);
        assertThat(expiringSessions.load("alice", "s2")).isEmpty();
        assertThat(service.loadForRead("alice").facts()).containsKey("occupation");

        service.deleteField("alice", "occupation");
        assertThat(service.loadForRead("alice").facts()).isEmpty();
    }
}

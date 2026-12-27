package com.nxch.agent.runtime.conversation;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.nxch.agent.runtime.config.ConversationProperties;
import com.nxch.agent.core.conversation.AssistantSnapshot;
import com.nxch.agent.core.conversation.ConversationNotFoundException;
import com.nxch.agent.core.conversation.ConversationPage;
import com.nxch.agent.core.conversation.ConversationSummary;
import com.nxch.agent.core.conversation.ConversationTurn;
import com.nxch.agent.core.guard.DefaultMasker;
import com.nxch.agent.core.runtime.Confidence;
import com.nxch.agent.core.runtime.Evidence;
import com.nxch.agent.core.runtime.TurnStatus;
import com.nxch.agent.core.session.SessionMessage;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.redis.core.HashOperations;
import org.springframework.data.redis.core.ListOperations;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ZSetOperations;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class RedisConversationHistoryStoreTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final String USER = "web-console";
    private static final String SESSION = "sess-1";
    private static final String TURN_KEY = RedisConversationHistoryStore.turnKey(USER, SESSION);
    private static final String META_KEY = RedisConversationHistoryStore.metaKey(USER);
    private static final String IDX_KEY = RedisConversationHistoryStore.idxKey(USER);

    private StringRedisTemplate redis;
    private ListOperations<String, String> lists;
    private HashOperations<String, Object, Object> hashes;
    private ZSetOperations<String, String> zsets;
    private ConversationProperties properties;
    private RedisConversationHistoryStore store;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        redis = mock(StringRedisTemplate.class);
        lists = mock(ListOperations.class);
        hashes = mock(HashOperations.class);
        zsets = mock(ZSetOperations.class);
        when(redis.opsForList()).thenReturn(lists);
        when(redis.opsForHash()).thenReturn(hashes);
        when(redis.opsForZSet()).thenReturn(zsets);
        properties = new ConversationProperties();
        store = new RedisConversationHistoryStore(redis, properties, new DefaultMasker());
    }

    @Test
    void appendTurnWritesThreeKeySpacesWithRetention() throws Exception {
        when(lists.rightPush(eq(TURN_KEY), anyString())).thenReturn(1L);
        when(zsets.zCard(IDX_KEY)).thenReturn(1L);

        store.appendTurn(USER, SESSION, turn("帮我查一下最近的需求", "结论：共 2 条需求"));

        ArgumentCaptor<String> turnJson = ArgumentCaptor.forClass(String.class);
        verify(lists).rightPush(eq(TURN_KEY), turnJson.capture());
        verify(lists).trim(TURN_KEY, -properties.getMaxTurns(), -1);
        verify(redis).expire(TURN_KEY, Duration.ofDays(7));

        ArgumentCaptor<String> metaJson = ArgumentCaptor.forClass(String.class);
        verify(hashes).put(eq(META_KEY), eq(SESSION), metaJson.capture());
        verify(redis).expire(META_KEY, Duration.ofDays(7));
        verify(zsets).add(eq(IDX_KEY), eq(SESSION), anyDouble());
        verify(redis).expire(IDX_KEY, Duration.ofDays(7));

        RedisConversationHistoryStore.MetaJson meta =
                MAPPER.readValue(metaJson.getValue(), RedisConversationHistoryStore.MetaJson.class);
        assertThat(meta.title()).isEqualTo("帮我查一下最近的需求");
        assertThat(meta.turnCount()).isEqualTo(1);
        assertThat(meta.lastSnippet()).isEqualTo("结论：共 2 条需求");
        assertThat(meta.titleLocked()).isFalse();
        assertThat(turnJson.getValue()).contains("结论：共 2 条需求");
    }

    @Test
    void appendTurnMasksSensitiveDataBeforePersisting() throws Exception {
        when(lists.rightPush(eq(TURN_KEY), anyString())).thenReturn(1L);
        when(zsets.zCard(IDX_KEY)).thenReturn(1L);
        String phone = "13800138000";
        String idCard = "110101199001011234";

        store.appendTurn(USER, SESSION, turn(
                "联系人 " + phone + "，身份证 " + idCard,
                "已记录 " + phone + " 与 " + idCard));

        ArgumentCaptor<String> turnJson = ArgumentCaptor.forClass(String.class);
        verify(lists).rightPush(eq(TURN_KEY), turnJson.capture());
        ArgumentCaptor<String> metaJson = ArgumentCaptor.forClass(String.class);
        verify(hashes).put(eq(META_KEY), eq(SESSION), metaJson.capture());

        assertThat(turnJson.getValue()).doesNotContain(phone, idCard)
                .contains("138****8000", "110*************34");
        assertThat(metaJson.getValue()).doesNotContain(phone, idCard).contains("138****8000");
        RedisConversationHistoryStore.MetaJson meta =
                MAPPER.readValue(metaJson.getValue(), RedisConversationHistoryStore.MetaJson.class);
        assertThat(meta.title()).doesNotContain(phone, idCard).contains("138****8000");
        assertThat(meta.lastSnippet()).doesNotContain(phone, idCard);
    }

    @Test
    void appendTurnEvictsOldestSessionWhenOverLimit() throws Exception {
        properties.setMaxSessions(2);
        when(lists.rightPush(eq(TURN_KEY), anyString())).thenReturn(1L);
        when(zsets.zCard(IDX_KEY)).thenReturn(3L);
        when(zsets.range(IDX_KEY, 0, 0)).thenReturn(Set.of("old-session"));

        store.appendTurn(USER, SESSION, turn("新会话", "好的"));

        String oldTurnKey = RedisConversationHistoryStore.turnKey(USER, "old-session");
        verify(redis).delete(oldTurnKey);
        verify(hashes).delete(META_KEY, "old-session");
        verify(zsets).remove(IDX_KEY, "old-session");
    }

    @Test
    void appendTurnKeepsUserTitleAfterRename() throws Exception {
        String renamed = MAPPER.writeValueAsString(new RedisConversationHistoryStore.MetaJson(
                "渠道酬金对账", true, 1000L, 2000L, 1, "旧摘要"));
        when(lists.rightPush(eq(TURN_KEY), anyString())).thenReturn(2L);
        when(hashes.get(META_KEY, SESSION)).thenReturn(renamed);
        when(zsets.zCard(IDX_KEY)).thenReturn(1L);

        store.appendTurn(USER, SESSION, turn("另一个说法", "好的"));

        ArgumentCaptor<String> metaJson = ArgumentCaptor.forClass(String.class);
        verify(hashes).put(eq(META_KEY), eq(SESSION), metaJson.capture());
        RedisConversationHistoryStore.MetaJson meta =
                MAPPER.readValue(metaJson.getValue(), RedisConversationHistoryStore.MetaJson.class);
        assertThat(meta.title()).isEqualTo("渠道酬金对账");
        assertThat(meta.titleLocked()).isTrue();
        assertThat(meta.createdAt()).isEqualTo(1000L);
        assertThat(meta.turnCount()).isEqualTo(2);
    }

    @Test
    void pageSkipsAndCleansExpiredSessions() throws Exception {
        Set<String> ids = new LinkedHashSet<>(List.of("expired", "fresh"));
        when(zsets.reverseRangeByScore(eq(IDX_KEY), anyDouble(), anyDouble(), anyLong(), anyLong()))
                .thenReturn(ids);
        long now = System.currentTimeMillis();
        String expiredMeta = MAPPER.writeValueAsString(new RedisConversationHistoryStore.MetaJson(
                "旧会话", false, now - days(9), now - days(8), 3, "旧"));
        String freshMeta = MAPPER.writeValueAsString(new RedisConversationHistoryStore.MetaJson(
                "新会话", false, now - 1000, now - 500, 2, "新"));
        when(hashes.multiGet(eq(META_KEY), anyList())).thenReturn(List.of(expiredMeta, freshMeta));

        ConversationPage page = store.page(USER, 20, null);

        assertThat(page.available()).isTrue();
        assertThat(page.items()).extracting(ConversationSummary::sessionId).containsExactly("fresh");
        String expiredTurnKey = RedisConversationHistoryStore.turnKey(USER, "expired");
        verify(redis).delete(expiredTurnKey);
        verify(hashes).delete(META_KEY, "expired");
        verify(zsets).remove(IDX_KEY, "expired");
    }

    @Test
    void pageReturnsCursorOnlyWhenPageIsFull() throws Exception {
        long now = System.currentTimeMillis();
        when(zsets.reverseRangeByScore(eq(IDX_KEY), anyDouble(), anyDouble(), anyLong(), anyLong()))
                .thenReturn(new LinkedHashSet<>(List.of("a", "b")));
        String meta = MAPPER.writeValueAsString(new RedisConversationHistoryStore.MetaJson(
                "标题", false, now - 1000, now - 500, 1, "摘要"));
        when(hashes.multiGet(eq(META_KEY), anyList())).thenReturn(List.of(meta, meta));
        when(zsets.score(IDX_KEY, "b")).thenReturn((double) (now - 500));

        ConversationPage page = store.page(USER, 2, null);

        assertThat(page.items()).hasSize(2);
        assertThat(page.nextBefore()).isEqualTo(now - 500);
    }

    @Test
    void pagePassesExclusiveBeforeCursor() {
        store.page(USER, 20, 5000L);

        verify(zsets).reverseRangeByScore(eq(IDX_KEY), eq(Double.NEGATIVE_INFINITY), eq(4999.0), eq(0L), eq(20L));
    }

    @Test
    void oversizedTurnDropsEvidenceSnippets() {
        String huge = "证".repeat(4000);
        List<Evidence> evidence = List.of(
                new Evidence("需求平台", 1, "2026-12-23", huge, false),
                new Evidence("需求平台", 2, "2026-12-23", huge, false),
                new Evidence("需求平台", 3, "2026-12-23", huge, false),
                new Evidence("需求平台", 4, "2026-12-23", huge, false),
                new Evidence("需求平台", 5, "2026-12-23", huge, false),
                new Evidence("需求平台", 6, "2026-12-23", huge, false),
                new Evidence("需求平台", 7, "2026-12-23", huge, false),
                new Evidence("需求平台", 8, "2026-12-23", huge, false),
                new Evidence("需求平台", 9, "2026-12-23", huge, false));
        ConversationTurn turn = new ConversationTurn(System.currentTimeMillis(), "查询需求",
                new AssistantSnapshot("结论：已查询", TurnStatus.COMPLETED, Confidence.MEDIUM,
                        List.of("查询需求列表"), evidence, List.of(), null, false, null), null);
        when(lists.rightPush(eq(TURN_KEY), anyString())).thenReturn(1L);
        when(zsets.zCard(IDX_KEY)).thenReturn(1L);

        store.appendTurn(USER, SESSION, turn);

        ArgumentCaptor<String> json = ArgumentCaptor.forClass(String.class);
        verify(lists).rightPush(eq(TURN_KEY), json.capture());
        assertThat(json.getValue().getBytes(StandardCharsets.UTF_8).length)
                .isLessThan(RedisConversationHistoryStore.MAX_TURN_BYTES);
        assertThat(json.getValue()).doesNotContain(huge);
        assertThat(json.getValue()).contains("结论：已查询");
    }

    @Test
    void loadToleratesMissingFieldsInOldTurns() {
        long now = System.currentTimeMillis();
        when(hashes.get(META_KEY, SESSION)).thenReturn(metaJson(now));
        when(lists.range(TURN_KEY, 0, -1)).thenReturn(List.of("{\"ts\":1,\"user\":\"你好\"}"));

        List<ConversationTurn> turns = store.load(USER, SESSION);

        assertThat(turns).hasSize(1);
        assertThat(turns.get(0).assistant().text()).isEmpty();
        assertThat(turns.get(0).assistant().status()).isEqualTo(TurnStatus.COMPLETED);
        assertThat(turns.get(0).assistant().confidence()).isEqualTo(Confidence.MEDIUM);
    }

    @Test
    void loadThrowsWhenSessionExpired() {
        when(hashes.get(META_KEY, SESSION)).thenReturn(metaJson(System.currentTimeMillis() - days(9)));

        assertThatThrownBy(() -> store.load(USER, SESSION))
                .isInstanceOf(ConversationNotFoundException.class);
    }

    @Test
    void renameKeepsUpdatedAtAndLocksTitle() {
        long now = System.currentTimeMillis();
        when(hashes.get(META_KEY, SESSION)).thenReturn(metaJson(now));

        ConversationSummary summary = store.rename(USER, SESSION, "  渠道酬金对账  ");

        assertThat(summary.title()).isEqualTo("渠道酬金对账");
        assertThat(summary.updatedAt()).isEqualTo(now);
        verify(hashes).put(eq(META_KEY), eq(SESSION), anyString());
        verify(redis).expire(META_KEY, Duration.ofDays(7));
    }

    @Test
    void deleteRemovesTurnMetaAndIndex() {
        store.delete(USER, SESSION);

        verify(redis).delete(TURN_KEY);
        verify(hashes).delete(META_KEY, SESSION);
        verify(zsets).remove(IDX_KEY, SESSION);
    }

    @Test
    void recentMessagesFlattenTurnsInOrder() throws Exception {
        ConversationTurn first = turn("第一问", "第一答");
        ConversationTurn second = turn("第二问", "第二答");
        when(lists.range(TURN_KEY, -2, -1)).thenReturn(List.of(
                MAPPER.writeValueAsString(first), MAPPER.writeValueAsString(second)));

        List<SessionMessage> messages = store.recentMessages(USER, SESSION, 4);

        assertThat(messages).extracting(SessionMessage::content)
                .containsExactly("第一问", "第一答", "第二问", "第二答");
        assertThat(messages).extracting(SessionMessage::role)
                .containsExactly("user", "assistant", "user", "assistant");
    }

    @Test
    void recentSlotsReturnsLastTurnSlots() throws Exception {
        ConversationTurn turn = new ConversationTurn(1L, "问题",
                new AssistantSnapshot("答复", TurnStatus.COMPLETED, Confidence.MEDIUM,
                        List.of(), List.of(), List.of(), null, false, null),
                "{\"tool\":\"rdmp_requirement_query\"}");
        when(lists.range(TURN_KEY, -1, -1)).thenReturn(List.of(MAPPER.writeValueAsString(turn)));

        Optional<String> slots = store.recentSlots(USER, SESSION);

        assertThat(slots).hasValueSatisfying(json -> assertThat(json).contains("rdmp_requirement_query"));
        verify(lists).range(TURN_KEY, -1, -1);
        verify(hashes, never()).get(anyString(), any());
    }

    private String metaJson(long updatedAt) {
        try {
            return MAPPER.writeValueAsString(new RedisConversationHistoryStore.MetaJson(
                    "会话", false, updatedAt, updatedAt, 1, "摘要"));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static long days(int n) {
        return Duration.ofDays(n).toMillis();
    }

    private static ConversationTurn turn(String user, String answer) {
        return new ConversationTurn(System.currentTimeMillis(), user,
                new AssistantSnapshot(answer, TurnStatus.COMPLETED, Confidence.MEDIUM,
                        List.of("理解你的需求"), List.of(), List.of(), null, false, null),
                "{\"tool\":null}");
    }
}

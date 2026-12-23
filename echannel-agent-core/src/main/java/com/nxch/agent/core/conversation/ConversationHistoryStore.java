package com.nxch.agent.core.conversation;

import com.nxch.agent.core.session.SessionMessage;

import java.util.List;
import java.util.Optional;

/**
 * 对话历史端口：与 {@code SessionStore} 并列，承载「可浏览、可续问」的历史记录。
 *
 * <p>所有方法都以用户标识为隔离维度；实现必须保证同一 {@code sessionId}
 * 在不同用户之间互不可见。历史写入失败不得影响当轮对话。</p>
 */
public interface ConversationHistoryStore {

    /** 按最近活跃倒序取一页会话摘要；存储不可用时返回 {@link ConversationPage#unavailable()}。 */
    ConversationPage page(String userId, int limit, Long before);

    /** 会话摘要；不存在或已过期时为空。 */
    Optional<ConversationSummary> summary(String userId, String sessionId);

    /** 按时间正序读取全部轮次。会话不存在或已过期时抛 {@link ConversationNotFoundException}。 */
    List<ConversationTurn> load(String userId, String sessionId);

    /** 追加一轮对话并刷新索引；实现应保证「有问必有答」原子可见。 */
    void appendTurn(String userId, String sessionId, ConversationTurn turn);

    /** 重命名会话，返回更新后的摘要；标题非法由 {@link ConversationTitles#normalize} 抛出。 */
    ConversationSummary rename(String userId, String sessionId, String title);

    /** 幂等删除会话的消息与索引。 */
    void delete(String userId, String sessionId);

    /** 续问恢复用：取最近若干轮折成的会话消息，按时间正序。 */
    List<SessionMessage> recentMessages(String userId, String sessionId, int maxMessages);

    /** 续问恢复用：最后一轮的对话槽位 JSON。 */
    Optional<String> recentSlots(String userId, String sessionId);

    /** 存储实现名称，用于健康检查与日志。 */
    String type();
}

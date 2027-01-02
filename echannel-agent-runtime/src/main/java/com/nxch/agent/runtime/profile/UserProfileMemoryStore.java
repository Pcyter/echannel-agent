package com.nxch.agent.runtime.profile;

import java.util.Optional;
import java.util.function.UnaryOperator;

/**
 * 用户画像存储端口。实现必须以 userId 为隔离边界；匿名/空白身份的写入由服务层拒绝，
 * 存储实现自身也不得为这些身份生成共享持久 key。
 */
public interface UserProfileMemoryStore {

    Optional<UserProfileMemory> load(String userId);

    void save(String userId, UserProfileMemory memory);

    void delete(String userId);

    /**
     * per-user 读—合并—写。实现必须保证同一用户的更新不互相覆盖；
     * 若操作返回原对象表示无需变更，实现可跳过写入与 TTL 续期。
     */
    UserProfileMemory merge(String userId, UnaryOperator<UserProfileMemory> operation);

    /** memory / redis，用于启动日志与诊断，不得返回 key 或画像正文。 */
    String type();
}

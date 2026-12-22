package com.nxch.agent.gateway.ratelimit;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.nxch.agent.gateway.filter.RateLimitFilter.TokenBucket;
import org.junit.jupiter.api.Test;

/**
 * TASK-20261220-gateway-cleanup-ratelimit：令牌桶纯逻辑单测。
 * 覆盖 acceptance.feature S3/S4/S5 的算法层行为：
 * 容量内全过、耗尽后拒、按速率恢复、补充封顶、参数校验。
 */
class TokenBucketTest {

    @Test
    void capacityAllowsBurst() {
        TokenBucket bucket = new TokenBucket(10, 0.0001); // 补充速率极低，视为只消耗
        for (int i = 0; i < 10; i++) {
            assertTrue(bucket.tryAcquire(), "容量 10 内的第 " + (i + 1) + " 个请求应通过");
        }
    }

    @Test
    void exhaustedThenRejected() {
        TokenBucket bucket = new TokenBucket(3, 0.0001);
        for (int i = 0; i < 3; i++) {
            assertTrue(bucket.tryAcquire());
        }
        assertFalse(bucket.tryAcquire(), "耗尽且未及补充时应拒绝");
        assertFalse(bucket.tryAcquire(), "持续拒绝直至补充");
    }

    @Test
    void refillsOverTime() throws InterruptedException {
        TokenBucket bucket = new TokenBucket(2, 100); // 每秒 100 个：10ms 即可补 1 个
        bucket.tryAcquire();
        bucket.tryAcquire();
        assertFalse(bucket.tryAcquire(), "先确认已耗尽");
        Thread.sleep(30); // 补充 >= 2 个（受容量封顶）
        assertTrue(bucket.tryAcquire(), "等待后令牌按速率恢复");
    }

    @Test
    void refillCappedAtCapacity() throws InterruptedException {
        TokenBucket bucket = new TokenBucket(2, 100);
        bucket.tryAcquire();
        bucket.tryAcquire();
        assertFalse(bucket.tryAcquire());
        Thread.sleep(50); // 名义上补充 5 个，但容量封顶为 2
        assertTrue(bucket.tryAcquire());
        assertTrue(bucket.tryAcquire());
        assertFalse(bucket.tryAcquire(), "补充不得超过容量 2");
    }

    @Test
    void rejectsInvalidConfig() {
        assertThrows(IllegalArgumentException.class, () -> new TokenBucket(0, 1));
        assertThrows(IllegalArgumentException.class, () -> new TokenBucket(1, 0));
        assertThrows(IllegalArgumentException.class, () -> new TokenBucket(1, -1));
    }
}

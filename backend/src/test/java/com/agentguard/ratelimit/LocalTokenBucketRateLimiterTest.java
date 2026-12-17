package com.agentguard.ratelimit;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class LocalTokenBucketRateLimiterTest {

    @Test
    void allowsBurstUpToCapacityThenBlocks() {
        LocalTokenBucketRateLimiter limiter = new LocalTokenBucketRateLimiter();
        String key = "agent:resource";

        assertThat(limiter.tryAcquire(key, 3).allowed()).isTrue();
        assertThat(limiter.tryAcquire(key, 3).allowed()).isTrue();
        assertThat(limiter.tryAcquire(key, 3).allowed()).isTrue();

        RateLimitResult blocked = limiter.tryAcquire(key, 3);
        assertThat(blocked.allowed()).isFalse();
        assertThat(blocked.retryAfterMs()).isPositive();
    }

    @Test
    void differentKeysAreIndependent() {
        LocalTokenBucketRateLimiter limiter = new LocalTokenBucketRateLimiter();
        assertThat(limiter.tryAcquire("a", 1).allowed()).isTrue();
        assertThat(limiter.tryAcquire("b", 1).allowed()).isTrue();
        assertThat(limiter.tryAcquire("a", 1).allowed()).isFalse();
    }

    @Test
    void tokensRefillOverTime() throws InterruptedException {
        LocalTokenBucketRateLimiter limiter = new LocalTokenBucketRateLimiter();
        assertThat(limiter.tryAcquire("refill", 10).allowed()).isTrue();
        for (int i = 0; i < 9; i++) {
            limiter.tryAcquire("refill", 10);
        }
        assertThat(limiter.tryAcquire("refill", 10).allowed()).isFalse();

        Thread.sleep(250);
        assertThat(limiter.tryAcquire("refill", 10).allowed()).isTrue();
    }

    @Test
    void zeroQpsAlwaysBlocks() {
        LocalTokenBucketRateLimiter limiter = new LocalTokenBucketRateLimiter();
        assertThat(limiter.tryAcquire("zero", 0).allowed()).isFalse();
    }
}

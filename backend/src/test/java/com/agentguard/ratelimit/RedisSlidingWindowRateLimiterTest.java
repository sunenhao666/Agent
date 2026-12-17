package com.agentguard.ratelimit;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 分布式滑动窗口限流的真实 Redis 验证（Testcontainers）。
 *
 * <p>默认不参与 CI（surefire 排除 tc 标签），需要本机有 Docker：
 * <pre>mvn test -Dgroups=tc -DexcludedGroups=</pre>
 *
 * <p>重点验证两件事：
 * <ol>
 *     <li>窗口内超限会被拒绝，且返回可用的重试时间；</li>
 *     <li>高并发下 Lua 脚本是原子的——20 个线程抢 5 个名额，只有 5 个成功。
 *         这正是"读计数再判断"这种非原子实现会出问题的地方。</li>
 * </ol>
 */
@Tag("tc")
class RedisSlidingWindowRateLimiterTest {

    private static final GenericContainer<?> REDIS =
            new GenericContainer<>(org.testcontainers.utility.DockerImageName.parse("redis:7-alpine"))
                    .withExposedPorts(6379)
                    .waitingFor(Wait.forLogMessage(".*Ready to accept connections.*", 1))
                    .withStartupTimeout(Duration.ofSeconds(60));

    private static LettuceConnectionFactory connectionFactory;
    private static RedisSlidingWindowRateLimiter limiter;

    @BeforeAll
    static void start() {
        REDIS.start();
        connectionFactory = new LettuceConnectionFactory(REDIS.getHost(), REDIS.getMappedPort(6379));
        connectionFactory.afterPropertiesSet();
        StringRedisTemplate template = new StringRedisTemplate(connectionFactory);
        template.afterPropertiesSet();
        limiter = new RedisSlidingWindowRateLimiter(template);
    }

    @AfterAll
    static void stop() {
        if (connectionFactory != null) {
            connectionFactory.destroy();
        }
        REDIS.stop();
    }

    @Test
    void blocksWhenWindowIsFull() {
        String key = "test:block:" + System.nanoTime();
        for (int i = 0; i < 3; i++) {
            assertThat(limiter.tryAcquire(key, 3).allowed()).isTrue();
        }
        RateLimitResult rejected = limiter.tryAcquire(key, 3);
        assertThat(rejected.allowed()).isFalse();
        assertThat(rejected.retryAfterMs()).isPositive();
    }

    @Test
    void windowSlidesSoSlotsAreReleased() throws InterruptedException {
        String key = "test:slide:" + System.nanoTime();
        assertThat(limiter.tryAcquire(key, 2).allowed()).isTrue();
        assertThat(limiter.tryAcquire(key, 2).allowed()).isTrue();
        assertThat(limiter.tryAcquire(key, 2).allowed()).isFalse();
        // 窗口是 1 秒，等它滑过去后名额恢复
        Thread.sleep(1100);
        assertThat(limiter.tryAcquire(key, 2).allowed()).isTrue();
    }

    @Test
    void concurrentRequestsNeverExceedLimit() throws InterruptedException {
        String key = "test:concurrent:" + System.nanoTime();
        int threads = 20;
        int limit = 5;
        AtomicInteger allowed = new AtomicInteger();
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch start = new CountDownLatch(1);
        CountDownLatch done = new CountDownLatch(threads);
        List<Runnable> tasks = new ArrayList<>();
        for (int i = 0; i < threads; i++) {
            tasks.add(() -> {
                try {
                    start.await();
                    if (limiter.tryAcquire(key, limit).allowed()) {
                        allowed.incrementAndGet();
                    }
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                } finally {
                    done.countDown();
                }
            });
        }
        tasks.forEach(pool::submit);
        start.countDown();
        assertThat(done.await(10, TimeUnit.SECONDS)).isTrue();
        pool.shutdown();

        // 原子性证明：无论并发多高，放行数都不会超过限额
        assertThat(allowed.get()).isEqualTo(limit);
    }
}

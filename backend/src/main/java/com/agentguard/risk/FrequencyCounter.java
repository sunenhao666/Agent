package com.agentguard.risk;

import org.springframework.stereotype.Component;

import java.util.concurrent.ConcurrentHashMap;

/**
 * 内存固定窗口计数器，用于"高频调用""多次越权"这类频率型风险规则。
 *
 * <p>单机够用；集群下应换成 Redis 的 INCR + EXPIRE（和限流器同理）。
 */
@Component
public class FrequencyCounter {

    private final ConcurrentHashMap<String, Window> windows = new ConcurrentHashMap<>();

    /**
     * 计数 +1 并返回当前窗口内的累计次数。
     */
    public long increment(String key, long windowSeconds) {
        long now = System.currentTimeMillis();
        Window window = windows.computeIfAbsent(key, k -> new Window(now));
        synchronized (window) {
            if (now - window.windowStartMillis >= windowSeconds * 1000) {
                window.windowStartMillis = now;
                window.count = 0;
            }
            window.count++;
            return window.count;
        }
    }

    public void reset(String key) {
        windows.remove(key);
    }

    private static class Window {
        private long windowStartMillis;
        private long count;

        private Window(long windowStartMillis) {
            this.windowStartMillis = windowStartMillis;
            this.count = 0;
        }
    }
}

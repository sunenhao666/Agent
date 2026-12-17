package com.agentguard.risk;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.util.concurrent.ConcurrentHashMap;

/**
 * 内存固定窗口计数器（单机默认实现）。
 */
@Component
@ConditionalOnProperty(prefix = "agentguard.risk", name = "counter-mode", havingValue = "local", matchIfMissing = true)
public class LocalFrequencyCounter implements FrequencyCounter {

    private final ConcurrentHashMap<String, Window> windows = new ConcurrentHashMap<>();

    @Override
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

    @Override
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

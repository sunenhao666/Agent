package com.agentguard.policy;

import com.agentguard.domain.entity.Policy;
import com.agentguard.repository.PolicyRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * 策略本地缓存。
 *
 * <p>策略是"读多写少"的数据：网关每个请求都要评估全部策略，直接查库会成为瓶颈。
 * 这里用 volatile + 写时失效（invalidate）实现最简单的本地缓存；
 * 集群部署时把缓存换成 Redis 广播或 Nacos 配置中心即可（面试可讲这个演进路径）。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class PolicyCache {

    private final PolicyRepository policyRepository;

    private volatile List<Policy> cache;

    public List<Policy> enabledPolicies() {
        List<Policy> current = cache;
        if (current == null) {
            synchronized (this) {
                current = cache;
                if (current == null) {
                    current = policyRepository.findByEnabledTrueOrderByPriorityDescIdAsc();
                    cache = current;
                    log.info("策略缓存已加载，启用策略数={}", current.size());
                }
            }
        }
        return current;
    }

    public void invalidate() {
        cache = null;
    }
}

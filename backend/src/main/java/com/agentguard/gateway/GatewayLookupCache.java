package com.agentguard.gateway;

import com.agentguard.config.AgentGuardProperties;
import com.agentguard.domain.entity.Agent;
import com.agentguard.domain.entity.Credential;
import com.agentguard.domain.entity.ToolResource;
import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.function.Function;

/**
 * 网关热路径查询缓存（Caffeine）。
 *
 * <p>网关每次调用都要查"资源 / 凭据 / Agent"三张表，属于典型的读多写少热数据。
 * 加一层短 TTL 缓存后，QPS 主要由内存命中支撑，数据库压力与请求量解耦。
 *
 * <p>关键取舍：
 * <ul>
 *     <li>TTL 很短（凭据/Agent 5 秒、资源 60 秒），是为了把"多实例下缓存不一致"的时间窗口压到可接受；</li>
 *     <li>吊销、轮换、改状态等写操作会主动失效本节点缓存；</li>
 *     <li>多实例部署时其他节点最多延迟一个 TTL 生效——这是最终一致，不是强一致，
 *         对"吊销"这类安全动作应当配合较短的 TTL（生产可降到 1 秒或改用广播）。</li>
 * </ul>
 */
@Component
public class GatewayLookupCache {

    private final boolean enabled;
    private final Cache<String, ToolResource> resourceCache;
    private final Cache<String, Credential> credentialCache;
    private final Cache<Long, Agent> agentCache;

    public GatewayLookupCache(AgentGuardProperties properties) {
        AgentGuardProperties.Cache cfg = properties.getCache();
        this.enabled = cfg.isEnabled();
        this.resourceCache = Caffeine.newBuilder()
                .maximumSize(1000)
                .expireAfterWrite(Duration.ofSeconds(cfg.getResourceTtlSeconds()))
                .recordStats()
                .build();
        this.credentialCache = Caffeine.newBuilder()
                .maximumSize(1000)
                .expireAfterWrite(Duration.ofSeconds(cfg.getCredentialTtlSeconds()))
                .recordStats()
                .build();
        this.agentCache = Caffeine.newBuilder()
                .maximumSize(1000)
                .expireAfterWrite(Duration.ofSeconds(cfg.getAgentTtlSeconds()))
                .recordStats()
                .build();
    }

    public ToolResource getResource(String code, Function<String, ToolResource> loader) {
        if (!enabled) {
            return loader.apply(code);
        }
        return resourceCache.get(code, loader);
    }

    public Credential getCredential(String keyId, Function<String, Credential> loader) {
        if (!enabled) {
            return loader.apply(keyId);
        }
        return credentialCache.get(keyId, loader);
    }

    public Agent getAgent(Long agentId, Function<Long, Agent> loader) {
        if (!enabled) {
            return loader.apply(agentId);
        }
        return agentCache.get(agentId, loader);
    }

    public void evictResource(String code) {
        resourceCache.invalidate(code);
    }

    public void evictCredential(String keyId) {
        credentialCache.invalidate(keyId);
    }

    public void evictAgent(Long agentId) {
        agentCache.invalidate(agentId);
    }

    public void evictAll() {
        resourceCache.invalidateAll();
        credentialCache.invalidateAll();
        agentCache.invalidateAll();
    }

    public Cache<String, ToolResource> resourceCache() {
        return resourceCache;
    }

    public Cache<String, Credential> credentialCache() {
        return credentialCache;
    }

    public Cache<Long, Agent> agentCache() {
        return agentCache;
    }
}

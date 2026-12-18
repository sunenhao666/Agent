package com.agentguard.llm;

import com.agentguard.common.BizException;
import com.agentguard.config.AgentGuardProperties;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 模型供应商注册表：把 yml 里的多供应商配置解析成可直接使用的 {@link LlmProviderConfig}。
 *
 * <p>设计要点：
 * <ul>
 *     <li><b>密钥只来自环境变量</b>（yml 里全是 {@code ${XXX_API_KEY:}} 占位），仓库里没有任何密钥；</li>
 *     <li><b>没有配置密钥的供应商不算"可用"</b>，请求指定它时明确报错，而不是拿空 key 去撞接口；</li>
 *     <li><b>向后兼容</b>：旧的 {@code agentguard.llm.base-url/api-key/model} 三件套仍然有效，
 *         会被注册成名为 {@code default-provider} 的供应商；</li>
 *     <li>支持<b>按请求覆盖模型</b>（同一个供应商换模型不用改配置）。</li>
 * </ul>
 */
@Slf4j
@Component
public class LlmProviderRegistry {

    private final AgentGuardProperties properties;
    private final Map<String, LlmProviderConfig> providers = new LinkedHashMap<>();

    public LlmProviderRegistry(AgentGuardProperties properties) {
        this.properties = properties;
        rebuild();
    }

    /** 解析配置（构造时调用一次；测试里也可以手动重建） */
    public final void rebuild() {
        providers.clear();
        AgentGuardProperties.Llm llm = properties.getLlm();
        double defaultTemperature = llm.getTemperature();

        llm.getProviders().forEach((name, provider) -> {
            if (provider.getBaseUrl() == null || provider.getBaseUrl().isBlank()) {
                log.warn("忽略供应商 {}：未配置 base-url", name);
                return;
            }
            providers.put(name.toLowerCase(), new LlmProviderConfig(
                    name.toLowerCase(),
                    provider.getProtocol() == null || provider.getProtocol().isBlank()
                            ? LlmProviderConfig.PROTOCOL_OPENAI : provider.getProtocol().toLowerCase(),
                    provider.getBaseUrl(),
                    provider.getApiKey(),
                    provider.getModel(),
                    provider.getTemperature() == null ? defaultTemperature : provider.getTemperature(),
                    provider.getMaxTokens()));
        });

        // 向后兼容：旧的三件套配置
        String legacyName = normalize(llm.getDefaultProvider());
        if (legacyName == null) {
            legacyName = "default";
        }
        if (!providers.containsKey(legacyName) && llm.getApiKey() != null && !llm.getApiKey().isBlank()) {
            if (llm.getBaseUrl() == null || llm.getBaseUrl().isBlank()) {
                log.warn("旧版 agentguard.llm.api-key 已配置，但缺少 base-url，忽略该供应商");
            } else {
                providers.put(legacyName, new LlmProviderConfig(legacyName, LlmProviderConfig.PROTOCOL_OPENAI,
                        llm.getBaseUrl(), llm.getApiKey(), llm.getModel(), defaultTemperature, null));
                log.info("由旧版 agentguard.llm.* 配置注册供应商 {}", legacyName);
            }
        }

        List<String> ready = providers.values().stream().filter(LlmProviderConfig::configured)
                .map(LlmProviderConfig::name).toList();
        if (ready.isEmpty()) {
            log.info("未配置任何可用的模型供应商（需要设置对应的 *_API_KEY 环境变量）");
        } else {
            log.info("已配置模型供应商: {}（默认: {}）", ready, defaultProviderName());
        }
    }

    /** 只要有任一供应商可用就视为启用，省掉"配了 key 忘了开开关" */
    public boolean enabled() {
        return properties.getLlm().isEnabled()
                || providers.values().stream().anyMatch(LlmProviderConfig::configured);
    }

    /**
     * 解析"默认供应商"。
     *
     * <p>规则（按顺序）：
     * <ol>
     *     <li>配置里显式指定了 default-provider，且它已配置密钥 → 用它；</li>
     *     <li>否则回退到<b>第一个已配置密钥的供应商</b>，并打 WARN；</li>
     *     <li>一个可用的都没有 → 返回配置里的名字（仅用于报错文案）。</li>
     * </ol>
     *
     * <p>第 2 条是刻意设计的：早期版本这里写死 "deepseek"，
     * 结果"只配了 OPENAI_API_KEY、没设默认供应商"的用户会收到"供应商 deepseek 未配置 API Key"，
     * 而 openai 其实已经配好了 —— 配置默认值不能假设用户用的是哪一家。
     */
    public String defaultProviderName() {
        String configured = normalize(properties.getLlm().getDefaultProvider());
        if (configured != null) {
            LlmProviderConfig config = providers.get(configured);
            if (config != null && config.configured()) {
                return configured;
            }
        }
        for (LlmProviderConfig config : providers.values()) {
            if (config.configured()) {
                if (configured != null) {
                    log.warn("默认供应商 {} 未配置密钥或不存在，自动回退到已配置的供应商 {}",
                            configured, config.name());
                }
                return config.name();
            }
        }
        return configured;
    }

    /** 列出所有供应商（含未配置密钥的，方便前端/自诊断展示） */
    public List<ProviderInfo> list() {
        List<ProviderInfo> result = new ArrayList<>();
        providers.forEach((name, config) -> result.add(new ProviderInfo(
                name, config.protocol(), config.model(), config.configured(),
                name.equals(defaultProviderName()))));
        return result;
    }

    /**
     * 解析一个可用的供应商配置。
     *
     * @param name          供应商名；为空则用默认供应商
     * @param modelOverride 可选：覆盖该供应商的默认模型
     */
    public LlmProviderConfig resolve(String name, String modelOverride) {
        boolean explicit = name != null && !name.isBlank();
        String key = explicit ? name.trim().toLowerCase() : defaultProviderName();
        if (key == null) {
            throw BizException.badRequest("未配置任何可用的模型供应商，请设置任一供应商的 API Key 环境变量"
                    + "（例如 DEEPSEEK_API_KEY / OPENAI_API_KEY / DASHSCOPE_API_KEY）");
        }
        LlmProviderConfig config = providers.get(key);
        if (config == null) {
            throw BizException.badRequest("未知的模型供应商: " + key
                    + "（可用: " + (providers.isEmpty() ? "无" : String.join(", ", providers.keySet())) + "）");
        }
        LlmProviderConfig resolved = config.withModel(modelOverride);
        if (resolved.apiKey() == null || resolved.apiKey().isBlank()) {
            throw BizException.badRequest("供应商 " + key + " 未配置 API Key，请设置对应的环境变量"
                    + "（可用的供应商: " + readyNames() + "）");
        }
        if (resolved.model() == null || resolved.model().isBlank()) {
            throw BizException.badRequest("供应商 " + key + " 未配置模型名，请在请求里传 model 或在配置里补全");
        }
        return resolved;
    }

    private String readyNames() {
        List<String> ready = providers.values().stream().filter(LlmProviderConfig::configured)
                .map(LlmProviderConfig::name).toList();
        return ready.isEmpty() ? "无" : String.join(", ", ready);
    }

    private static String normalize(String name) {
        return name == null || name.isBlank() ? null : name.trim().toLowerCase();
    }

    /** 供前端/自诊断展示的供应商信息（不含密钥） */
    public record ProviderInfo(String name, String protocol, String model, boolean configured, boolean isDefault) {
    }
}

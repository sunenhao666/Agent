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
        String legacyName = llm.getDefaultProvider() == null || llm.getDefaultProvider().isBlank()
                ? "deepseek" : llm.getDefaultProvider().toLowerCase();
        if (!providers.containsKey(legacyName)
                && llm.getApiKey() != null && !llm.getApiKey().isBlank()) {
            providers.put(legacyName, new LlmProviderConfig(legacyName, LlmProviderConfig.PROTOCOL_OPENAI,
                    llm.getBaseUrl(), llm.getApiKey(), llm.getModel(), defaultTemperature, null));
            log.info("由旧版 agentguard.llm.* 配置注册供应商 {}", legacyName);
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

    public String defaultProviderName() {
        String name = properties.getLlm().getDefaultProvider();
        return name == null || name.isBlank() ? "deepseek" : name.toLowerCase();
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
        String key = name == null || name.isBlank() ? defaultProviderName() : name.trim().toLowerCase();
        LlmProviderConfig config = providers.get(key);
        if (config == null) {
            throw BizException.badRequest("未知的模型供应商: " + key
                    + "（可用: " + (providers.isEmpty() ? "无" : String.join(", ", providers.keySet())) + "）");
        }
        LlmProviderConfig resolved = config.withModel(modelOverride);
        if (resolved.apiKey() == null || resolved.apiKey().isBlank()) {
            throw BizException.badRequest("供应商 " + key + " 未配置 API Key，请设置对应的环境变量");
        }
        if (resolved.model() == null || resolved.model().isBlank()) {
            throw BizException.badRequest("供应商 " + key + " 未配置模型名，请在请求里传 model 或在配置里补全");
        }
        return resolved;
    }

    /** 供前端/自诊断展示的供应商信息（不含密钥） */
    public record ProviderInfo(String name, String protocol, String model, boolean configured, boolean isDefault) {
    }
}

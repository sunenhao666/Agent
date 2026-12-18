package com.agentguard.llm;

import com.agentguard.common.BizException;
import com.agentguard.config.AgentGuardProperties;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 多供应商解析：默认供应商、按请求覆盖模型、密钥缺失时报错、旧配置兼容。
 */
class LlmProviderRegistryTest {

    private static AgentGuardProperties.Llm.Provider provider(String baseUrl, String apiKey, String model) {
        AgentGuardProperties.Llm.Provider p = new AgentGuardProperties.Llm.Provider();
        p.setBaseUrl(baseUrl);
        p.setApiKey(apiKey);
        p.setModel(model);
        return p;
    }

    private static LlmProviderRegistry registry(AgentGuardProperties.Llm llm) {
        AgentGuardProperties properties = new AgentGuardProperties();
        properties.setLlm(llm);
        return new LlmProviderRegistry(properties);
    }

    @Test
    @DisplayName("配置了多个供应商：默认用 default-provider，其余按名字解析")
    void resolvesDefaultAndNamedProviders() {
        AgentGuardProperties.Llm llm = new AgentGuardProperties.Llm();
        llm.setDefaultProvider("deepseek");
        Map<String, AgentGuardProperties.Llm.Provider> providers = new LinkedHashMap<>();
        providers.put("deepseek", provider("https://api.deepseek.com", "sk-deepseek", "deepseek-chat"));
        providers.put("dashscope", provider("https://dashscope.aliyuncs.com/compatible-mode/v1", "sk-qwen", "qwen-plus"));
        llm.setProviders(providers);

        LlmProviderRegistry registry = registry(llm);

        assertThat(registry.enabled()).isTrue();
        assertThat(registry.resolve(null, null).name()).isEqualTo("deepseek");
        assertThat(registry.resolve("dashscope", null).model()).isEqualTo("qwen-plus");
        assertThat(registry.list()).extracting(LlmProviderRegistry.ProviderInfo::name)
                .containsExactly("deepseek", "dashscope");
    }

    @Test
    @DisplayName("请求里可以覆盖模型名，不用改配置")
    void modelCanBeOverriddenPerRequest() {
        AgentGuardProperties.Llm llm = new AgentGuardProperties.Llm();
        llm.setProviders(Map.of("openai", provider("https://api.openai.com/v1", "sk-openai", "gpt-4o-mini")));

        LlmProviderConfig config = registry(llm).resolve("openai", "gpt-4o");

        assertThat(config.model()).isEqualTo("gpt-4o");
    }

    @Test
    @DisplayName("未知供应商 / 未配置密钥 / 未配置模型：明确报错，而不是拿空 key 去撞接口")
    void failsFastOnUnusableProvider() {
        AgentGuardProperties.Llm llm = new AgentGuardProperties.Llm();
        llm.setProviders(Map.of("zhipu", provider("https://open.bigmodel.cn/api/paas/v4", "", "glm-4-plus")));
        LlmProviderRegistry registry = registry(llm);

        assertThatThrownBy(() -> registry.resolve("unknown", null))
                .isInstanceOf(BizException.class)
                .hasMessageContaining("未知的模型供应商");
        assertThatThrownBy(() -> registry.resolve("zhipu", null))
                .isInstanceOf(BizException.class)
                .hasMessageContaining("未配置 API Key");
        assertThat(registry.enabled()).isFalse();
    }

    @Test
    @DisplayName("旧版单供应商配置仍然可用（DEEPSEEK_API_KEY 用法不变）")
    void legacySingleProviderStillWorks() {
        AgentGuardProperties.Llm llm = new AgentGuardProperties.Llm();
        llm.setDefaultProvider("deepseek");
        llm.setApiKey("sk-legacy");
        llm.setBaseUrl("https://api.deepseek.com");
        llm.setModel("deepseek-chat");

        LlmProviderRegistry registry = registry(llm);

        assertThat(registry.enabled()).isTrue();
        LlmProviderConfig config = registry.resolve(null, null);
        assertThat(config.name()).isEqualTo("deepseek");
        assertThat(config.apiKey()).isEqualTo("sk-legacy");
        assertThat(config.protocol()).isEqualTo(LlmProviderConfig.PROTOCOL_OPENAI);
    }

    @Test
    @DisplayName("显式配置的供应商优先于旧版三件套")
    void explicitProviderWinsOverLegacy() {
        AgentGuardProperties.Llm llm = new AgentGuardProperties.Llm();
        llm.setDefaultProvider("deepseek");
        llm.setApiKey("sk-legacy");
        llm.setModel("deepseek-chat");
        llm.setProviders(Map.of("deepseek", provider("https://api.deepseek.com", "sk-explicit", "deepseek-reasoner")));

        assertThat(registry(llm).resolve(null, null).apiKey()).isEqualTo("sk-explicit");
    }

    @Test
    @DisplayName("Anthropic 协议能被识别")
    void anthropicProtocolIsKept() {
        AgentGuardProperties.Llm.Provider p = provider("https://api.anthropic.com", "sk-ant", "claude-3-5-sonnet-latest");
        p.setProtocol("anthropic");
        AgentGuardProperties.Llm llm = new AgentGuardProperties.Llm();
        llm.setProviders(Map.of("anthropic", p));

        assertThat(registry(llm).resolve("anthropic", null).isAnthropic()).isTrue();
    }

    @Test
    @DisplayName("默认供应商没配密钥时自动回退到已配置的供应商（不再写死 deepseek）")
    void fallsBackToConfiguredProviderWhenDefaultIsUnusable() {
        AgentGuardProperties.Llm llm = new AgentGuardProperties.Llm();
        llm.setDefaultProvider("deepseek");           // 默认指向 deepseek，但用户只配了 openai 的 key
        Map<String, AgentGuardProperties.Llm.Provider> providers = new LinkedHashMap<>();
        providers.put("deepseek", provider("https://api.deepseek.com", "", "deepseek-chat"));
        providers.put("openai", provider("https://api.openai.com/v1", "sk-openai", "gpt-4o-mini"));
        llm.setProviders(providers);

        LlmProviderRegistry registry = registry(llm);

        assertThat(registry.resolve(null, null).name()).isEqualTo("openai");
        assertThat(registry.list()).filteredOn(LlmProviderRegistry.ProviderInfo::isDefault)
                .extracting(LlmProviderRegistry.ProviderInfo::name).containsExactly("openai");
        // 显式点名没配 key 的供应商仍然要报错，不能偷偷换成别人
        assertThatThrownBy(() -> registry.resolve("deepseek", null))
                .isInstanceOf(BizException.class)
                .hasMessageContaining("未配置 API Key");
    }

    @Test
    @DisplayName("一个可用供应商都没有：报\"未配置任何可用供应商\"，而不是点名某家厂商")
    void noProviderConfigured() {
        AgentGuardProperties.Llm llm = new AgentGuardProperties.Llm();
        llm.setProviders(Map.of("deepseek", provider("https://api.deepseek.com", "", "deepseek-chat")));

        LlmProviderRegistry registry = registry(llm);

        assertThat(registry.enabled()).isFalse();
        assertThatThrownBy(() -> registry.resolve(null, null))
                .isInstanceOf(BizException.class)
                .hasMessageContaining("未配置任何可用的模型供应商");
    }

    @Test
    @DisplayName("不写死厂商名：没设 default-provider 时用第一个已配置的供应商")
    void blankDefaultProviderUsesFirstConfigured() {
        AgentGuardProperties.Llm llm = new AgentGuardProperties.Llm();
        llm.setDefaultProvider(null);
        Map<String, AgentGuardProperties.Llm.Provider> providers = new LinkedHashMap<>();
        providers.put("moonshot", provider("https://api.moonshot.cn/v1", "sk-kimi", "moonshot-v1-8k"));
        providers.put("zhipu", provider("https://open.bigmodel.cn/api/paas/v4", "sk-glm", "glm-4-plus"));
        llm.setProviders(providers);

        assertThat(registry(llm).resolve(null, null).name()).isEqualTo("moonshot");
    }
}

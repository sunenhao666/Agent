package com.agentguard.config;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 平台自定义配置，对应 application.yml 中的 agentguard.*。
 */
@Getter
@Setter
@ConfigurationProperties(prefix = "agentguard")
public class AgentGuardProperties {

    private Jwt jwt = new Jwt();
    private RateLimit ratelimit = new RateLimit();
    private Gateway gateway = new Gateway();
    private Risk risk = new Risk();
    private Seed seed = new Seed();
    private Cache cache = new Cache();
    private Policy policy = new Policy();
    private Audit audit = new Audit();
    private Approval approval = new Approval();
    private Mcp mcp = new Mcp();
    private Llm llm = new Llm();

    @Getter
    @Setter
    public static class Jwt {
        private String secret;
        private long adminTokenTtlSeconds = 86400;
        private long agentTokenTtlSeconds = 300;
    }

    @Getter
    @Setter
    public static class RateLimit {
        /** local | redis */
        private String mode = "local";
    }

    @Getter
    @Setter
    public static class Gateway {
        private int connectTimeoutMs = 3000;
        private int readTimeoutMs = 8000;
        private int summaryMaxLength = 1000;
        private List<String> allowedUpstreamHosts = new ArrayList<>();
    }

    @Getter
    @Setter
    public static class Risk {
        private int highFrequencyPerMinute = 600;
        private int autoSuspendDeniedAttempts = 10;
        private int autoSuspendWindowSeconds = 300;
        /** local | redis */
        private String counterMode = "local";
    }

    @Getter
    @Setter
    public static class Seed {
        private boolean enabled = true;
    }

    /** 网关热路径查询缓存 */
    @Getter
    @Setter
    public static class Cache {
        private boolean enabled = true;
        private int resourceTtlSeconds = 60;
        private int credentialTtlSeconds = 5;
        private int agentTtlSeconds = 5;
    }

    @Getter
    @Setter
    public static class Policy {
        private Broadcast broadcast = new Broadcast();

        @Getter
        @Setter
        public static class Broadcast {
            /** 是否用 Redis pub/sub 广播策略失效（多实例部署必须开启） */
            private boolean enabled = false;
            private String channel = "agentguard:policy:invalidate";
        }
    }

    @Getter
    @Setter
    public static class Audit {
        /** db（同步直写）| kafka（投递到消息队列，异步批量入库） */
        private String mode = "db";
        private String topic = "agentguard.audit";
        private String groupId = "agentguard-audit-consumer";
        private int batchSize = 200;
        /** 审计哈希链的分区数（本地模式固定为 1） */
        private int chainPartitions = 1;
    }

    @Getter
    @Setter
    public static class Approval {
        /** 审批单有效期（秒） */
        private int ttlSeconds = 900;
    }

    @Getter
    @Setter
    public static class Mcp {
        private boolean enabled = true;
        private String serverName = "agentguard-mcp";
        private String serverVersion = "1.0.0";
    }

    @Getter
    @Setter
    public static class Llm {
        /** 总开关；即使为 false，只要配置了任一供应商密钥也会自动启用 */
        private boolean enabled = false;
        /** 默认供应商名（请求里没指定 provider 时用它） */
        private String defaultProvider = "deepseek";
        private int maxRounds = 6;
        private double temperature = 0.2;

        // ---------- 以下三个字段是"旧版单供应商"配置，保留兼容 ----------
        // 当 providers 里没有同名供应商时，用它们注册一个名为 default-provider 的供应商，
        // 这样老文档里的 DEEPSEEK_API_KEY + AGENTGUARD_LLM_ENABLED 用法继续可用。
        private String baseUrl = "https://api.deepseek.com";
        private String apiKey = "";
        private String model = "deepseek-chat";

        /** 多供应商配置：key = 供应商名（deepseek / openai / dashscope / anthropic ...） */
        private Map<String, Provider> providers = new LinkedHashMap<>();

        @Getter
        @Setter
        public static class Provider {
            /** openai（默认，兼容协议）| anthropic */
            private String protocol = "openai";
            private String baseUrl;
            private String apiKey;
            private String model;
            private Double temperature;
            private Integer maxTokens;
        }
    }
}

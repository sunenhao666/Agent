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
    private Security security = new Security();

    @Getter
    @Setter
    public static class Jwt {
        /**
         * 仓库内置的演示密钥。默认值写在 yml 里只是为了"开箱能跑"，
         * 任何真实部署都必须用 AGENTGUARD_JWT_SECRET 覆盖 —— 见 {@link #requireExplicitSecret}。
         */
        public static final String DEMO_DEFAULT_SECRET = "agentguard-demo-secret-key-please-change-in-production-2026";

        private String secret;
        private long adminTokenTtlSeconds = 86400;
        private long agentTokenTtlSeconds = 300;
        /**
         * 为 true 时，启动阶段发现密钥仍是内置演示值就直接拒绝启动（fail-fast）。
         * 默认 false（本地演示要能跑），mysql profile 里设为 true。
         */
        private boolean requireExplicitSecret = false;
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
        /**
         * 追加的注入特征正则（大小写不敏感）。内置规则是底线，这里用于按业务补充，
         * 不需要改代码重新发版。
         */
        private List<String> extraInjectionPatterns = new ArrayList<>();
    }

    @Getter
    @Setter
    public static class Seed {
        private boolean enabled = true;
        /** 演示管理员初始口令：可用 AGENTGUARD_SEED_ADMIN_PASSWORD 覆盖 */
        private String adminPassword = "Admin@123";
        /** 演示审计员初始口令：可用 AGENTGUARD_SEED_AUDITOR_PASSWORD 覆盖 */
        private String auditorPassword = "Audit@123";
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
        /** 策略时间窗条件（startTime/endTime/daysOfWeek）按这个时区解释 */
        private String zoneId = "Asia/Shanghai";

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
        /**
         * 审计哈希链的分区数：必须与 Kafka topic 的分区数一致，
         * 否则消息会全部落进同一个分区（分链失去意义）。db 直写模式固定按 1 条链写。
         */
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
        /**
         * 默认供应商名（请求里没指定 provider 时用它）。
         *
         * <p>故意不写死任何厂商名：留空或指向的供应商没配密钥时，
         * 会自动回退到"第一个已配置密钥的供应商"，避免"只配了 OpenAI 却报 DeepSeek 没配 key"。
         */
        private String defaultProvider;
        private int maxRounds = 6;
        private double temperature = 0.2;

        // ---------- 以下三个字段是"旧版单供应商"配置，保留兼容 ----------
        // 当 providers 里没有同名供应商时，用它们注册一个供应商（名字取 default-provider，没有则叫 default），
        // 这样老文档里的 DEEPSEEK_API_KEY + AGENTGUARD_LLM_ENABLED 用法继续可用。
        private String baseUrl;
        private String apiKey = "";
        private String model;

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

    @Getter
    @Setter
    public static class Security {
        /**
         * CORS 允许的来源模式。默认 "*" 只为本地演示方便，
         * 生产必须收敛成具体域名（否则任意网站都能带着浏览器调管理台接口）。
         */
        private List<String> allowedOriginPatterns = new ArrayList<>(List.of("*"));
    }
}

package com.agentguard.config;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.ArrayList;
import java.util.List;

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
    }

    @Getter
    @Setter
    public static class Seed {
        private boolean enabled = true;
    }
}

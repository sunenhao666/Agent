package com.agentguard;

import com.agentguard.config.AgentGuardProperties;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.autoconfigure.security.servlet.UserDetailsServiceAutoConfiguration;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.cache.annotation.EnableCaching;
import org.springframework.scheduling.annotation.EnableAsync;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * Agent 鉴权管控平台启动类。
 *
 * <p>四个核心能力：
 * <ul>
 *     <li>身份与凭据：Agent API Key 签发 / 轮换 / 吊销，OAuth2 client_credentials 短期令牌</li>
 *     <li>权限策略：ABAC 策略引擎，Deny 优先 + 默认拒绝</li>
 *     <li>统一网关：所有 Agent 调用工具都先过网关，做鉴权、鉴权策略、限流、风控、脱敏</li>
 *     <li>审计风控：全量调用审计 + 风险事件告警</li>
 * </ul>
 */
@SpringBootApplication(exclude = {UserDetailsServiceAutoConfiguration.class})
@EnableCaching
@EnableAsync
@EnableScheduling
@EnableConfigurationProperties(AgentGuardProperties.class)
public class AgentGuardApplication {

    public static void main(String[] args) {
        SpringApplication.run(AgentGuardApplication.class, args);
    }
}

package com.agentguard.config;

import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Contact;
import io.swagger.v3.oas.models.info.Info;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class OpenApiConfig {

    @Bean
    public OpenAPI agentGuardOpenApi() {
        return new OpenAPI().info(new Info()
                .title("AgentGuard - Agent 鉴权管控平台 API")
                .version("1.0.0")
                .description("身份凭据 / 权限策略 / 审计风控 / 统一网关。管理台接口需 Bearer 管理令牌；"
                        + "网关接口 /gw/{resourceCode}/** 需 Agent API Key 或 Agent 短期令牌。")
                .contact(new Contact().name("AgentGuard")));
    }
}

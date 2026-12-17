package com.agentguard.config;

import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

import java.net.InetAddress;
import java.util.UUID;

/**
 * 实例标识。集群部署时用来区分"这次请求是哪个节点处理的"，
 * 压测与多实例验证（全局限流、策略一致性）都依赖它。
 *
 * <p>优先级：环境变量 INSTANCE_ID &gt; 主机名 &gt; 随机后缀。
 */
@Component
public class InstanceInfo {

    private static final String ID = resolve();

    public static String id() {
        return ID;
    }

    private static String resolve() {
        String fromEnv = System.getenv("INSTANCE_ID");
        if (fromEnv != null && !fromEnv.isBlank()) {
            return fromEnv.trim();
        }
        try {
            String host = InetAddress.getLocalHost().getHostName();
            if (host != null && !host.isBlank()) {
                return host;
            }
        } catch (Exception ignored) {
            // 取不到主机名就用随机后缀
        }
        return "instance-" + UUID.randomUUID().toString().substring(0, 8);
    }

    /** 供需要 Environment 的场景使用（例如读取 server.port） */
    public static String describe(Environment environment) {
        return ID + ":" + environment.getProperty("server.port", "8080");
    }
}

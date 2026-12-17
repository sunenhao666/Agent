package com.agentguard.common;

import java.security.SecureRandom;
import java.util.Base64;
import java.util.UUID;

/**
 * ID 与随机串生成工具。
 */
public final class IdUtils {

    private static final SecureRandom RANDOM = new SecureRandom();
    private static final String ALPHABET = "abcdefghijkmnpqrstuvwxyzABCDEFGHJKLMNPQRSTUVWXYZ23456789";

    private IdUtils() {
    }

    /** 网关请求追踪 ID */
    public static String requestId() {
        return "req_" + UUID.randomUUID().toString().replace("-", "").substring(0, 20);
    }

    /** 随机串（用于 keyId / secret 的熵部分） */
    public static String randomString(int length) {
        StringBuilder sb = new StringBuilder(length);
        for (int i = 0; i < length; i++) {
            sb.append(ALPHABET.charAt(RANDOM.nextInt(ALPHABET.length())));
        }
        return sb.toString();
    }

    /** 随机字节的 Base64 URL 编码（用于 salt） */
    public static String randomSalt(int bytes) {
        byte[] buf = new byte[bytes];
        RANDOM.nextBytes(buf);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(buf);
    }
}

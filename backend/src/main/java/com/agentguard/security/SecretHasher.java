package com.agentguard.security;

import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;

/**
 * API Secret 的哈希与常量时间比对。
 *
 * <p>为什么不用 BCrypt：BCrypt 适合"低熵口令"，故意做慢以抵抗字典攻击；
 * 而 API Secret 是 40+ 位随机串，暴力猜解不可行，网关又是高 QPS 路径，
 * 因此用 salt + SHA-256（加盐防彩虹表），并用常量时间比对防时序侧信道。
 * 管理员密码仍然是 BCrypt。
 */
@Component
public class SecretHasher {

    public String hash(String salt, String secret) {
        return sha256Hex(salt + ":" + secret);
    }

    public boolean matches(String salt, String secret, String expectedHash) {
        if (salt == null || secret == null || expectedHash == null) {
            return false;
        }
        byte[] actual = hash(salt, secret).getBytes(StandardCharsets.UTF_8);
        byte[] expected = expectedHash.getBytes(StandardCharsets.UTF_8);
        return MessageDigest.isEqual(actual, expected);
    }

    /** 生成用于界面展示的脱敏串，如 sk_live_ab12****xyz9 */
    public String mask(String secret) {
        if (secret == null || secret.length() <= 12) {
            return "****";
        }
        return secret.substring(0, 8) + "****" + secret.substring(secret.length() - 4);
    }

    private String sha256Hex(String input) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(md.digest(input.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException("SHA-256 不可用", e);
        }
    }
}

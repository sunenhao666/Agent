package com.agentguard.policy;

/**
 * IPv4 网段匹配工具，用于策略里的 ipCidrs 条件。
 */
public final class IpMatcher {

    private IpMatcher() {
    }

    public static boolean matches(String ip, String cidr) {
        if (ip == null || cidr == null || cidr.isBlank()) {
            return false;
        }
        String normalizedIp = normalize(ip);
        if (!cidr.contains("/")) {
            return normalizedIp.equals(normalize(cidr));
        }
        String[] parts = cidr.trim().split("/");
        if (parts.length != 2) {
            return false;
        }
        long ipLong = toLong(normalizedIp);
        long netLong = toLong(normalize(parts[0]));
        int prefix;
        try {
            prefix = Integer.parseInt(parts[1].trim());
        } catch (NumberFormatException e) {
            return false;
        }
        if (ipLong < 0 || netLong < 0 || prefix < 0 || prefix > 32) {
            return false;
        }
        long mask = prefix == 0 ? 0L : (0xFFFFFFFFL << (32 - prefix)) & 0xFFFFFFFFL;
        return (ipLong & mask) == (netLong & mask);
    }

    /** 本机回环地址在 IPv6 下会写成 0:0:0:0:0:0:0:1，统一折算成 127.0.0.1 */
    private static String normalize(String ip) {
        String trimmed = ip.trim();
        if ("0:0:0:0:0:0:0:1".equals(trimmed) || "::1".equals(trimmed)) {
            return "127.0.0.1";
        }
        return trimmed;
    }

    private static long toLong(String ip) {
        String[] segments = ip.split("\\.");
        if (segments.length != 4) {
            return -1;
        }
        long result = 0;
        for (String segment : segments) {
            int value;
            try {
                value = Integer.parseInt(segment);
            } catch (NumberFormatException e) {
                return -1;
            }
            if (value < 0 || value > 255) {
                return -1;
            }
            result = (result << 8) | value;
        }
        return result;
    }
}

package com.agentguard.policy;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class IpMatcherTest {

    @Test
    void matchesExactIp() {
        assertThat(IpMatcher.matches("127.0.0.1", "127.0.0.1")).isTrue();
        assertThat(IpMatcher.matches("127.0.0.2", "127.0.0.1")).isFalse();
    }

    @Test
    void matchesCidr() {
        assertThat(IpMatcher.matches("10.1.2.3", "10.0.0.0/8")).isTrue();
        assertThat(IpMatcher.matches("11.1.2.3", "10.0.0.0/8")).isFalse();
        assertThat(IpMatcher.matches("192.168.1.100", "192.168.1.0/24")).isTrue();
        assertThat(IpMatcher.matches("192.168.2.100", "192.168.1.0/24")).isFalse();
        assertThat(IpMatcher.matches("8.8.8.8", "0.0.0.0/0")).isTrue();
    }

    @Test
    void normalizesIpv6Loopback() {
        assertThat(IpMatcher.matches("0:0:0:0:0:0:0:1", "127.0.0.1/32")).isTrue();
        assertThat(IpMatcher.matches("::1", "127.0.0.0/8")).isTrue();
    }

    @Test
    void handlesInvalidInput() {
        assertThat(IpMatcher.matches("not-an-ip", "10.0.0.0/8")).isFalse();
        assertThat(IpMatcher.matches("10.0.0.1", "10.0.0.0/99")).isFalse();
        assertThat(IpMatcher.matches(null, "10.0.0.0/8")).isFalse();
    }
}

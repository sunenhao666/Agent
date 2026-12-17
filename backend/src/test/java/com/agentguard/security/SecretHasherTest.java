package com.agentguard.security;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class SecretHasherTest {

    private final SecretHasher hasher = new SecretHasher();

    @Test
    void hashIsDeterministicForSameSalt() {
        String hash1 = hasher.hash("salt-1", "sk_secret");
        String hash2 = hasher.hash("salt-1", "sk_secret");
        assertThat(hash1).isEqualTo(hash2);
        assertThat(hash1).hasSize(64);
    }

    @Test
    void differentSaltProducesDifferentHash() {
        assertThat(hasher.hash("salt-1", "sk_secret")).isNotEqualTo(hasher.hash("salt-2", "sk_secret"));
    }

    @Test
    void matchesOnlyCorrectSecret() {
        String hash = hasher.hash("salt-1", "sk_secret");
        assertThat(hasher.matches("salt-1", "sk_secret", hash)).isTrue();
        assertThat(hasher.matches("salt-1", "sk_wrong", hash)).isFalse();
        assertThat(hasher.matches("salt-2", "sk_secret", hash)).isFalse();
        assertThat(hasher.matches(null, "sk_secret", hash)).isFalse();
    }

    @Test
    void maskHidesMiddlePart() {
        String masked = hasher.mask("sk_demo_customer_service_2026");
        assertThat(masked).startsWith("sk_demo_").contains("****").endsWith("2026");
        assertThat(masked).doesNotContain("customer_service");
    }
}

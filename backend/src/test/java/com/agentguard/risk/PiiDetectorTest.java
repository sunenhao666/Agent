package com.agentguard.risk;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class PiiDetectorTest {

    @Test
    void detectsSensitiveData() {
        assertThat(PiiDetector.contains("手机号 13812345678")).isTrue();
        assertThat(PiiDetector.contains("身份证 110101199003071234")).isTrue();
        assertThat(PiiDetector.contains("邮箱 zhangsan@example.com")).isTrue();
        assertThat(PiiDetector.contains("银行卡 6222021234567890123")).isTrue();
        assertThat(PiiDetector.contains("今天天气不错")).isFalse();
        assertThat(PiiDetector.contains(null)).isFalse();
    }

    @Test
    void masksSensitiveData() {
        String masked = PiiDetector.mask("phone=13812345678, id=110101199003071234, "
                + "mail=zhangsan@example.com, card=6222021234567890123");

        assertThat(masked).doesNotContain("13812345678");
        assertThat(masked).doesNotContain("110101199003071234");
        assertThat(masked).doesNotContain("zhangsan@example.com");
        assertThat(masked).doesNotContain("6222021234567890123");

        assertThat(masked).contains("138****5678");
        assertThat(masked).contains("110101********1234");
        assertThat(masked).contains("z***@example.com");
    }

    @Test
    void doesNotTouchOrdinaryNumbers() {
        String text = "订单号 ORD20261217 数量 3 金额 199";
        assertThat(PiiDetector.mask(text)).isEqualTo(text);
    }
}

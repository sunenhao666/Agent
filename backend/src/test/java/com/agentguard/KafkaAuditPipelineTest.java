package com.agentguard;

import com.agentguard.audit.AuditChainService;
import com.agentguard.repository.AuditLogRepository;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.kafka.ConfluentKafkaContainer;
import org.testcontainers.utility.DockerImageName;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 审计管道端到端测试（需要 Docker，默认不参与 CI）：
 * <pre>mvn test -Ptc -Dtest=KafkaAuditPipelineTest</pre>
 *
 * <p>验证链路：网关 -> Kafka -> 消费者批量落库 -> 哈希链可校验。
 * 顺带验证"网关主链路不被审计阻塞"：请求返回时，审计行可能还没入库。
 */
@Tag("tc")
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
                "agentguard.demo.base-url=http://127.0.0.1:${local.server.port}",
                "agentguard.audit.mode=kafka",
                "agentguard.risk.auto-suspend-denied-attempts=100000",
                "agentguard.risk.high-frequency-per-minute=100000"
        })
class KafkaAuditPipelineTest {

    private static final String TOPIC = "agentguard.audit.test";
    private static final String GROUP = "agentguard-audit-test-" + UUID.randomUUID().toString().substring(0, 8);

    // Confluent 镜像的启动日志与 Testcontainers 的等待条件匹配；
    // apache/kafka 原生镜像（KRaft）日志格式不同，需要自己写等待策略。
    // 如果本机已经有一个 Kafka（例如 docker-compose 起的），设置环境变量 KAFKA_BOOTSTRAP
    // 即可跳过容器、直接连它，省掉拉镜像的时间。
    private static final ConfluentKafkaContainer KAFKA;
    private static final String EXTERNAL_BOOTSTRAP = System.getenv("KAFKA_BOOTSTRAP");

    static {
        if (EXTERNAL_BOOTSTRAP == null || EXTERNAL_BOOTSTRAP.isBlank()) {
            KAFKA = new ConfluentKafkaContainer(DockerImageName.parse("confluentinc/cp-kafka:7.6.1"));
            KAFKA.start();
        } else {
            KAFKA = null;
        }
    }

    @DynamicPropertySource
    static void kafkaProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.kafka.bootstrap-servers",
                () -> KAFKA == null ? EXTERNAL_BOOTSTRAP : KAFKA.getBootstrapServers());
        registry.add("agentguard.audit.topic", () -> TOPIC);
        registry.add("agentguard.audit.group-id", () -> GROUP);
    }

    @AfterAll
    static void stopKafka() {
        if (KAFKA != null) {
            KAFKA.stop();
        }
    }

    @Autowired
    private TestRestTemplate rest;

    @Autowired
    private AuditLogRepository auditLogRepository;

    @Autowired
    private AuditChainService auditChainService;

    @BeforeEach
    void setUpRestTemplate() {
        rest.getRestTemplate().setRequestFactory(new JdkClientHttpRequestFactory());
    }

    @Test
    @DisplayName("网关事件经 Kafka 落库，且哈希链可校验")
    void auditEventsFlowThroughKafka() throws InterruptedException {
        long baseline = auditLogRepository.count();
        for (int i = 0; i < 5; i++) {
            HttpHeaders headers = new HttpHeaders();
            headers.setContentType(MediaType.APPLICATION_JSON);
            headers.set("X-Agent-Key", "ak_demo_cs01:sk_demo_customer_service_2026");
            ResponseEntity<String> response = rest.exchange("/gw/weather.query", HttpMethod.POST,
                    new HttpEntity<>("{\"city\":\"Beijing\"}", headers), String.class);
            assertThat(response.getStatusCode().value()).isEqualTo(200);
        }

        // 等待消费者把事件写进数据库
        long deadline = System.currentTimeMillis() + 30_000;
        while (System.currentTimeMillis() < deadline && auditLogRepository.count() < baseline + 5) {
            Thread.sleep(300);
        }
        assertThat(auditLogRepository.count()).isGreaterThanOrEqualTo(baseline + 5);

        AuditChainService.ChainVerifyResult result = auditChainService.verify(1);
        assertThat(result.valid()).as(result.message()).isTrue();
    }
}

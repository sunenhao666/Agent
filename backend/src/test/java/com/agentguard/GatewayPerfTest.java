package com.agentguard;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.JdkClientHttpRequestFactory;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 网关压测（默认不参与 CI）：{@code mvn test -Pperf -Dtest=GatewayPerfTest}
 *
 * <p>压的是"真实 HTTP 链路"：Tomcat -> 过滤器链 -> 上游转发 -> 异步审计，
 * 不是纯内存的单元测试，所以数字可以直接写进简历（注明机器配置与并发数）。
 *
 * <p>可调参数（系统属性）：
 * <pre>-Dperf.threads=50 -Dperf.seconds=30 -Dperf.warmup=500</pre>
 */
@Tag("perf")
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
                "agentguard.demo.base-url=http://127.0.0.1:${local.server.port}",
                "agentguard.risk.auto-suspend-denied-attempts=1000000",
                "agentguard.risk.high-frequency-per-minute=1000000",
                "agentguard.cache.enabled=true",
                // 压测前要把被压资源的 maxQps 调高，资源缓存 TTL 设短一点，避免读到旧上限
                "agentguard.cache.resource-ttl-seconds=1"
        })
class GatewayPerfTest {

    @LocalServerPort
    private int port;

    @Autowired
    private TestRestTemplate rest;

    @Test
    @DisplayName("网关吞吐与延迟（并发压测）")
    void gatewayThroughput() throws Exception {
        rest.getRestTemplate().setRequestFactory(new JdkClientHttpRequestFactory());

        int threads = Integer.getInteger("perf.threads", 50);
        int seconds = Integer.getInteger("perf.seconds", 20);
        int warmup = Integer.getInteger("perf.warmup", 500);

        // 压测专用 Agent + 凭据，并把被压资源的 QPS 上限调高，避免限流把数字压歪
        String agentCode = "perf-agent-" + UUID.randomUUID().toString().substring(0, 8);
        Long agentId = createAgent(agentCode);
        String[] credential = createCredential(agentId);
        raiseResourceQps("weather.query", 100_000);

        String baseUrl = "http://127.0.0.1:" + port;
        HttpClient client = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(5))
                .build();
        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(baseUrl + "/gw/weather.query"))
                .timeout(Duration.ofSeconds(10))
                .header("Content-Type", "application/json")
                .header("X-Agent-Key", credential[0] + ":" + credential[1])
                .POST(HttpRequest.BodyPublishers.ofString("{\"city\":\"Beijing\"}"))
                .build();

        // 预热：让 JIT、连接池、缓存都进入稳态
        for (int i = 0; i < warmup; i++) {
            client.send(request, HttpResponse.BodyHandlers.discarding());
        }

        List<Long> latencies = Collections.synchronizedList(new ArrayList<>());
        AtomicInteger errors = new AtomicInteger();
        AtomicInteger rateLimited = new AtomicInteger();
        AtomicLong total = new AtomicLong();
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch start = new CountDownLatch(1);
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(seconds);

        for (int t = 0; t < threads; t++) {
            pool.submit(() -> {
                try {
                    start.await();
                    while (System.nanoTime() < deadline) {
                        long begin = System.nanoTime();
                        HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());
                        long costMicros = (System.nanoTime() - begin) / 1000;
                        total.incrementAndGet();
                        if (response.statusCode() == 200) {
                            latencies.add(costMicros);
                        } else if (response.statusCode() == 429) {
                            rateLimited.incrementAndGet();
                        } else {
                            errors.incrementAndGet();
                        }
                    }
                } catch (Exception e) {
                    errors.incrementAndGet();
                }
            });
        }

        long startNanos = System.nanoTime();
        start.countDown();
        pool.shutdown();
        assertThat(pool.awaitTermination(seconds + 60, TimeUnit.SECONDS)).isTrue();
        double elapsedSeconds = (System.nanoTime() - startNanos) / 1_000_000_000.0;

        printReport(threads, elapsedSeconds, total.get(), latencies, errors.get(), rateLimited.get());

        assertThat(errors.get()).as("非 200/429 的错误数").isLessThan((int) Math.max(total.get() / 100, 1));
        assertThat(percentile(latencies, 0.95)).as("P95 延迟（微秒）").isLessThan(1_000_000);
    }

    private void printReport(int threads, double seconds, long total, List<Long> latencies, int errors, int limited) {
        double qps = total / seconds;
        System.out.println("\n================ 网关压测报告 ================");
        System.out.printf("并发线程: %d    压测时长: %.1f s    总请求: %d%n", threads, seconds, total);
        System.out.printf("吞吐: %.0f QPS    错误: %d    被限流: %d%n", qps, errors, limited);
        System.out.printf("P50: %.2f ms    P95: %.2f ms    P99: %.2f ms%n",
                percentile(latencies, 0.50) / 1000.0,
                percentile(latencies, 0.95) / 1000.0,
                percentile(latencies, 0.99) / 1000.0);
        System.out.println("==============================================\n");
    }

    private static long percentile(List<Long> values, double p) {
        if (values.isEmpty()) {
            return 0;
        }
        List<Long> sorted = new ArrayList<>(values);
        Collections.sort(sorted);
        int index = (int) Math.ceil(sorted.size() * p) - 1;
        return sorted.get(Math.max(0, Math.min(index, sorted.size() - 1)));
    }

    // ------------------------------------------------------------------ 准备数据

    private HttpHeaders adminHeaders() {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.setBearerAuth(adminToken());
        return headers;
    }

    private String adminToken() {
        ResponseEntity<JsonNode> response = rest.postForEntity("/api/admin/auth/login",
                Map.of("username", "admin", "password", "Admin@123"), JsonNode.class);
        return response.getBody().path("data").path("accessToken").asText();
    }

    private Long createAgent(String code) {
        ResponseEntity<JsonNode> response = rest.exchange("/api/admin/agents", HttpMethod.POST,
                new HttpEntity<>(Map.of("code", code, "name", "压测 Agent", "maxQps", 100_000), adminHeaders()),
                JsonNode.class);
        assertThat(response.getStatusCode().value()).isEqualTo(200);
        return response.getBody().path("data").path("id").asLong();
    }

    private String[] createCredential(Long agentId) {
        ResponseEntity<JsonNode> response = rest.exchange("/api/admin/agents/" + agentId + "/credentials",
                HttpMethod.POST,
                new HttpEntity<>(Map.of("scopes", "*", "description", "perf-test"), adminHeaders()),
                JsonNode.class);
        JsonNode data = response.getBody().path("data");
        return new String[]{data.path("keyId").asText(), data.path("secret").asText()};
    }

    private void raiseResourceQps(String code, int maxQps) {
        ResponseEntity<JsonNode> list = rest.exchange("/api/admin/resources?keyword=" + code + "&page=1&size=20",
                HttpMethod.GET, new HttpEntity<>(adminHeaders()), JsonNode.class);
        JsonNode items = list.getBody().path("data").path("items");
        Long id = null;
        for (JsonNode item : items) {
            if (code.equals(item.path("code").asText())) {
                id = item.path("id").asLong();
                break;
            }
        }
        assertThat(id).as("资源 " + code + " 应存在").isNotNull();

        Map<String, Object> body = Map.of(
                "code", code,
                "name", "天气查询",
                "type", "HTTP_TOOL",
                "httpMethod", "POST",
                "upstreamUrl", "http://127.0.0.1:" + port + "/demo/weather/query",
                "riskLevel", "LOW",
                "maxQps", maxQps,
                "enabled", true);
        ResponseEntity<JsonNode> updated = rest.exchange("/api/admin/resources/" + id, HttpMethod.PUT,
                new HttpEntity<>(body, adminHeaders()), JsonNode.class);
        assertThat(updated.getStatusCode().value()).isEqualTo(200);
    }
}

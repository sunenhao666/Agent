package com.agentguard.benchmark;

import com.agentguard.domain.entity.Policy;
import com.agentguard.domain.enums.PolicyEffect;
import com.agentguard.domain.enums.SubjectType;
import com.agentguard.policy.DecisionResult;
import com.agentguard.policy.PolicyEngine;
import com.agentguard.policy.PolicyRequest;
import org.openjdk.jmh.annotations.Benchmark;
import org.openjdk.jmh.annotations.BenchmarkMode;
import org.openjdk.jmh.annotations.Fork;
import org.openjdk.jmh.annotations.Measurement;
import org.openjdk.jmh.annotations.Mode;
import org.openjdk.jmh.annotations.OutputTimeUnit;
import org.openjdk.jmh.annotations.Scope;
import org.openjdk.jmh.annotations.Setup;
import org.openjdk.jmh.annotations.State;
import org.openjdk.jmh.annotations.Warmup;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.TimeUnit;

/**
 * 策略引擎基准测试（JMH）。
 *
 * <p>运行：<pre>mvn -Pbenchmark -DskipTests package && java -jar target/benchmarks.jar</pre>
 *
 * <p>意义：策略评估是网关每个请求都要跑的纯 CPU 逻辑，
 * 它必须足够快，否则网关自己就成了瓶颈。这里给出可复现的微基准数字，
 * 面试时可以说"单次评估 XX 纳秒，20 条策略下 XX 万 QPS"。
 */
@State(Scope.Benchmark)
@BenchmarkMode(Mode.Throughput)
@OutputTimeUnit(TimeUnit.MICROSECONDS)
@Warmup(iterations = 3, time = 1)
@Measurement(iterations = 5, time = 2)
@Fork(1)
public class PolicyEngineBenchmark {

    private PolicyEngine engine;
    private List<Policy> policies;
    private PolicyRequest allowRequest;
    private PolicyRequest denyRequest;
    private PolicyRequest missRequest;

    @Setup
    public void setUp() {
        // 引擎的纯函数入口不依赖 Spring 上下文，PolicyCache 传 null 即可
        engine = new PolicyEngine(null);
        policies = new ArrayList<>();
        policies.add(policy("禁止退款", 1000, PolicyEffect.DENY, SubjectType.ANY, null, "payment.*", null));
        policies.add(policy("禁止删文件", 1000, PolicyEffect.DENY, SubjectType.ANY, null, "file.*", null));
        policies.add(policy("运维禁 CRM", 500, PolicyEffect.DENY, SubjectType.AGENT,
                "ops-automation-agent", "crm.*", null));
        policies.add(policy("客服可读客户", 200, PolicyEffect.ALLOW, SubjectType.AGENT,
                "customer-service-bot", "crm.customer.read,knowledge.search,weather.query", null));
        policies.add(policy("数据分析", 200, PolicyEffect.ALLOW, SubjectType.AGENT,
                "data-analysis-agent", "knowledge.search,weather.query", null));
        policies.add(policy("运维可下单", 200, PolicyEffect.ALLOW, SubjectType.AGENT,
                "ops-automation-agent", "order.create,order.cancel",
                "{\"ipCidrs\":[\"127.0.0.1/32\",\"10.0.0.0/8\"],\"maxQps\":5}"));
        policies.add(policy("公共天气", 100, PolicyEffect.ALLOW, SubjectType.ANY, null, "weather.query", null));
        policies.add(policy("公共回显", 50, PolicyEffect.ALLOW, SubjectType.ANY, null, "demo.echo", null));
        // 模拟策略规模增长：再补 12 条无关策略，验证评估耗时随策略数线性增长
        for (int i = 0; i < 12; i++) {
            policies.add(policy("填充策略-" + i, 10, PolicyEffect.ALLOW, SubjectType.AGENT_TAG,
                    "tag-" + i, "filler" + i + ".read", null));
        }
        Instant now = Instant.now();        allowRequest = new PolicyRequest("customer-service-bot", Set.of("customer-facing"),
                "weather.query", "invoke", "127.0.0.1", now);
        denyRequest = new PolicyRequest("ops-automation-agent", Set.of("internal"),
                "payment.refund", "invoke", "10.1.2.3", now);
        missRequest = new PolicyRequest("data-analysis-agent", Set.of("internal"),
                "unknown.resource", "invoke", "127.0.0.1", now);
    }

    @Benchmark
    public DecisionResult allowHit() {
        return engine.evaluate(policies, allowRequest);
    }

    @Benchmark
    public DecisionResult denyHit() {
        return engine.evaluate(policies, denyRequest);
    }

    @Benchmark
    public DecisionResult defaultDeny() {
        return engine.evaluate(policies, missRequest);
    }

    private static Policy policy(String name, int priority, PolicyEffect effect, SubjectType subjectType,
                                 String subjectValue, String resourcePattern, String conditionsJson) {
        Policy policy = new Policy();
        policy.setName(name);
        policy.setPriority(priority);
        policy.setEffect(effect);
        policy.setSubjectType(subjectType);
        policy.setSubjectValue(subjectValue);
        policy.setResourcePattern(resourcePattern);
        policy.setActions("invoke");
        policy.setConditionsJson(conditionsJson);
        policy.setEnabled(true);
        return policy;
    }
}

package com.agentguard.config;

import com.agentguard.domain.entity.*;
import com.agentguard.domain.enums.*;
import com.agentguard.repository.*;
import com.agentguard.security.SecretHasher;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.env.Environment;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;

/**
 * 演示数据初始化：只在空库时执行一次。
 *
 * <p>包含三个演示 Agent、六类资源、若干策略、演示凭据，以及一批历史审计数据，
 * 让控制台一打开就有内容可看。演示凭据的 secret 是固定的（方便你直接体验网关），
 * 真实环境绝不能这样做 —— 所以 {@code agentguard.seed.enabled} 在 mysql profile 里默认关闭。
 */
@Slf4j
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(prefix = "agentguard.seed", name = "enabled", havingValue = "true", matchIfMissing = true)
public class DataSeeder implements ApplicationRunner {

    /** 仓库里公开的演示口令：一旦真的被灌进持久化库，等于把管理员账号送人 */
    private static final List<String> DEMO_PASSWORDS = List.of("Admin@123", "Audit@123");

    /**
     * 演示资源的入参 JSON Schema。
     *
     * <p>没有它，MCP tools/list 只能给模型一个笼统的 {@code payload} 对象，
     * 模型只能靠描述猜参数；配上之后模型能按字段名准确传参。
     */
    private static final Map<String, String> INPUT_SCHEMAS = Map.of(
            "weather.query", """
                    {"type":"object","properties":{"city":{"type":"string","description":"城市名，例如 Beijing"}},"required":["city"],"additionalProperties":false}""",
            "knowledge.search", """
                    {"type":"object","properties":{"query":{"type":"string","description":"检索关键词"},"topK":{"type":"integer","description":"返回条数，可选"}},"required":["query"],"additionalProperties":false}""",
            "order.create", """
                    {"type":"object","properties":{"sku":{"type":"string","description":"商品编码，例如 SKU-001"},"quantity":{"type":"integer","description":"购买数量"}},"required":["sku","quantity"],"additionalProperties":false}""",
            "order.cancel", """
                    {"type":"object","properties":{"orderId":{"type":"string","description":"要取消的订单号"},"reason":{"type":"string","description":"取消原因，可选"}},"required":["orderId"],"additionalProperties":false}""",
            "payment.refund", """
                    {"type":"object","properties":{"orderId":{"type":"string","description":"要退款的订单号"},"amount":{"type":"number","description":"退款金额（元）"}},"required":["orderId","amount"],"additionalProperties":false}""");

    private final AdminUserRepository adminUserRepository;
    private final AgentRepository agentRepository;
    private final CredentialRepository credentialRepository;
    private final ToolResourceRepository resourceRepository;
    private final PolicyRepository policyRepository;
    private final AuditLogRepository auditLogRepository;
    private final RiskEventRepository riskEventRepository;
    private final PasswordEncoder passwordEncoder;
    private final SecretHasher secretHasher;
    private final com.agentguard.audit.AuditChainService auditChainService;
    private final AgentGuardProperties properties;

    private final Environment environment;

    /**
     * 演示上游地址在运行时解析（而不是启动时注入），
     * 这样集成测试用随机端口时，资源也能指向正确的上游。
     */
    private String demoBase() {
        return environment.getProperty("agentguard.demo.base-url", "http://127.0.0.1:8080");
    }

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        if (adminUserRepository.count() > 0) {
            log.info("检测到已有数据，跳过演示数据初始化");
            return;
        }
        warnIfPersistentDatabase();
        seedAdmins();
        List<Agent> agents = seedAgents();
        seedCredentials(agents);
        seedResources();
        seedPolicies();
        seedAuditLogs(agents);
        log.info("演示数据初始化完成：管理员 admin（初始口令来自 agentguard.seed.admin-password），Agent 凭据见 README");
    }

    /**
     * 演示数据里的管理员口令与 Agent secret 都是仓库里公开的固定值。
     * 灌进内存库无所谓（重启即丢），灌进 MySQL 就等于给生产开了后门，所以必须吵一声。
     */
    private void warnIfPersistentDatabase() {
        String url = environment.getProperty("spring.datasource.url", "");
        if (url.toLowerCase(Locale.ROOT).contains("h2:mem")) {
            return;
        }
        log.error("正在向持久化数据库（{}）灌入演示数据：包含公开的演示口令与固定 Agent secret！"
                + "生产环境请设置 AGENTGUARD_SEED_ENABLED=false", url);
    }

    private void seedAdmins() {
        String adminPassword = properties.getSeed().getAdminPassword();
        String auditorPassword = properties.getSeed().getAuditorPassword();
        if (DEMO_PASSWORDS.contains(adminPassword) || DEMO_PASSWORDS.contains(auditorPassword)) {
            log.warn("演示管理员口令仍是仓库默认值（admin/Admin@123、auditor/Audit@123），"
                    + "请用 AGENTGUARD_SEED_ADMIN_PASSWORD / AGENTGUARD_SEED_AUDITOR_PASSWORD 覆盖");
        }

        AdminUser admin = new AdminUser();
        admin.setUsername("admin");
        admin.setPasswordHash(passwordEncoder.encode(adminPassword));
        admin.setDisplayName("平台管理员");
        admin.setRoles("ROLE_ADMIN,ROLE_AUDITOR");
        admin.setEnabled(true);
        adminUserRepository.save(admin);

        AdminUser auditor = new AdminUser();
        auditor.setUsername("auditor");
        auditor.setPasswordHash(passwordEncoder.encode(auditorPassword));
        auditor.setDisplayName("安全审计员");
        auditor.setRoles("ROLE_AUDITOR");
        auditor.setEnabled(true);
        adminUserRepository.save(auditor);
    }

    private List<Agent> seedAgents() {
        Agent cs = new Agent();
        cs.setCode("customer-service-bot");
        cs.setName("智能客服 Agent");
        cs.setDescription("回答客户咨询，可查询客户资料与知识库");
        cs.setOwner("客服部");
        cs.setTags("customer-facing,production");
        cs.setMaxQps(50);
        cs.setStatus(AgentStatus.ACTIVE);

        Agent da = new Agent();
        da.setCode("data-analysis-agent");
        da.setName("数据分析 Agent");
        da.setDescription("检索知识库并生成报表，不允许写操作");
        da.setOwner("数据部");
        da.setTags("internal,analytics");
        da.setMaxQps(20);
        da.setStatus(AgentStatus.ACTIVE);

        Agent ops = new Agent();
        ops.setCode("ops-automation-agent");
        ops.setName("运维自动化 Agent");
        ops.setDescription("自动创建订单等运维动作，禁止触碰客户资料与资金类接口");
        ops.setOwner("运维部");
        ops.setTags("internal,automation");
        ops.setMaxQps(10);
        ops.setStatus(AgentStatus.ACTIVE);

        return agentRepository.saveAll(List.of(cs, da, ops));
    }

    private void seedCredentials(List<Agent> agents) {
        createCredential(agents.get(0), "ak_demo_cs01", "sk_demo_customer_service_2026",
                "weather.query,knowledge.search,crm.customer.read", "客服 Agent 演示凭据");
        createCredential(agents.get(1), "ak_demo_da01", "sk_demo_data_analysis_2026",
                "weather.query,knowledge.search", "数据分析 Agent 演示凭据");
        createCredential(agents.get(2), "ak_demo_ops01", "sk_demo_ops_automation_2026",
                "order.create,order.cancel,knowledge.search,weather.query", "运维 Agent 演示凭据");
    }

    private void createCredential(Agent agent, String keyId, String secret, String scopes, String description) {
        String salt = "demo-salt-" + keyId;
        Credential credential = new Credential();
        credential.setAgentId(agent.getId());
        credential.setKeyId(keyId);
        credential.setSecretSalt(salt);
        credential.setSecretHash(secretHasher.hash(salt, secret));
        credential.setSecretMasked(secretHasher.mask(secret));
        credential.setScopes(scopes);
        credential.setStatus(CredentialStatus.ACTIVE);
        credential.setDescription(description);
        credentialRepository.save(credential);
    }

    private void seedResources() {
        saveResource("weather.query", "天气查询", ResourceType.HTTP_TOOL, "POST",
                demoBase() + "/demo/weather/query", RiskLevel.LOW, false, 100,
                "demo,read-only", "查询城市天气，演示用的低风险工具");
        saveResource("knowledge.search", "知识库检索", ResourceType.HTTP_TOOL, "POST",
                demoBase() + "/demo/knowledge/search", RiskLevel.LOW, true, 100,
                "demo,read-only", "检索知识库；响应里含联系方式，演示脱敏");
        saveResource("crm.customer.read", "客户资料查询", ResourceType.HTTP_TOOL, "GET",
                demoBase() + "/demo/crm/customer", RiskLevel.HIGH, true, 50,
                "crm,sensitive", "返回手机号/身份证等敏感字段，必须脱敏");
        saveResource("order.create", "创建订单", ResourceType.HTTP_TOOL, "POST",
                demoBase() + "/demo/order/create", RiskLevel.MEDIUM, false, 20,
                "order,write", "写操作，限制 QPS 与来源网段");
        saveResource("order.cancel", "取消订单", ResourceType.HTTP_TOOL, "POST",
                demoBase() + "/demo/order/cancel", RiskLevel.HIGH, false, 10,
                "order,write,approval", "高风险写操作，必须人工审批后才能执行", true);
        saveResource("payment.refund", "订单退款", ResourceType.HTTP_TOOL, "POST",
                demoBase() + "/demo/payment/refund", RiskLevel.CRITICAL, false, 5,
                "payment,write", "资金类操作，默认禁止任何 Agent 调用");
        saveResource("file.delete", "删除文件", ResourceType.HTTP_TOOL, "DELETE",
                demoBase() + "/demo/file/delete", RiskLevel.CRITICAL, false, 5,
                "system,write", "高危操作，默认禁止");
        saveResource("demo.echo", "回显调试接口", ResourceType.HTTP_TOOL, "POST",
                demoBase() + "/demo/echo", RiskLevel.LOW, false, 100,
                "demo,debug", "把请求原样返回，用于调试网关链路");
    }

    private void saveResource(String code, String name, ResourceType type, String method, String upstream,
                              RiskLevel risk, boolean piiMasking, int maxQps, String tags, String description) {
        saveResource(code, name, type, method, upstream, risk, piiMasking, maxQps, tags, description, false);
    }

    private void saveResource(String code, String name, ResourceType type, String method, String upstream,
                              RiskLevel risk, boolean piiMasking, int maxQps, String tags, String description,
                              boolean requireApproval) {
        ToolResource resource = new ToolResource();
        resource.setCode(code);
        resource.setName(name);
        resource.setType(type);
        resource.setHttpMethod(method);
        resource.setUpstreamUrl(upstream);
        resource.setRiskLevel(risk);
        resource.setPiiMasking(piiMasking);
        resource.setTimeoutMs(8000);
        resource.setMaxQps(maxQps);
        resource.setRequireApproval(requireApproval);
        resource.setTags(tags);
        resource.setDescription(description);
        resource.setInputSchemaJson(INPUT_SCHEMAS.get(code));
        resource.setEnabled(true);
        resourceRepository.save(resource);
    }

    private void seedPolicies() {
        savePolicy("禁止任何 Agent 退款", "资金类接口一律拒绝", 1000, PolicyEffect.DENY,
                SubjectType.ANY, null, "payment.*", null, true);
        savePolicy("禁止任何 Agent 删除文件", "高危系统操作一律拒绝", 1000, PolicyEffect.DENY,
                SubjectType.ANY, null, "file.*", null, true);
        savePolicy("运维 Agent 禁止访问 CRM", "运维自动化 Agent 不允许碰客户资料", 500, PolicyEffect.DENY,
                SubjectType.AGENT, "ops-automation-agent", "crm.*", null, true);
        savePolicy("客服 Agent 可查客户与知识库", null, 200, PolicyEffect.ALLOW,
                SubjectType.AGENT, "customer-service-bot",
                "crm.customer.read,knowledge.search,weather.query", null, true);
        savePolicy("数据分析 Agent 可检索知识库", null, 200, PolicyEffect.ALLOW,
                SubjectType.AGENT, "data-analysis-agent", "knowledge.search,weather.query", null, true);
        savePolicy("运维 Agent 可创建订单（限内网 + 5 QPS）",
                "演示条件：来源网段 + QPS 上限", 200, PolicyEffect.ALLOW,
                SubjectType.AGENT, "ops-automation-agent", "order.create,order.cancel,knowledge.search,weather.query",
                "{\"ipCidrs\":[\"127.0.0.1/32\",\"10.0.0.0/8\"],\"maxQps\":5}", true);
        savePolicy("所有 Agent 可查天气", "公共低风险工具", 100, PolicyEffect.ALLOW,
                SubjectType.ANY, null, "weather.query", null, true);
        savePolicy("所有 Agent 可用回显接口", "调试用", 50, PolicyEffect.ALLOW,
                SubjectType.ANY, null, "demo.echo", null, true);
        savePolicy("示例：内部 Agent 仅工作时间可检索知识库（默认停用）",
                "启用后，带 internal 标签的 Agent 只能在工作日 09:00-18:00 访问知识库",
                150, PolicyEffect.ALLOW, SubjectType.AGENT_TAG, "internal", "knowledge.search",
                "{\"startTime\":\"09:00\",\"endTime\":\"18:00\",\"daysOfWeek\":[1,2,3,4,5]}", false);
    }

    private void savePolicy(String name, String description, int priority, PolicyEffect effect,
                            SubjectType subjectType, String subjectValue, String resourcePattern,
                            String conditionsJson, boolean enabled) {
        Policy policy = new Policy();
        policy.setName(name);
        policy.setDescription(description);
        policy.setPriority(priority);
        policy.setEffect(effect);
        policy.setSubjectType(subjectType);
        policy.setSubjectValue(subjectValue);
        policy.setResourcePattern(resourcePattern);
        policy.setActions("invoke");
        policy.setConditionsJson(conditionsJson);
        policy.setEnabled(enabled);
        policyRepository.save(policy);
    }

    /** 造一批历史审计数据，让仪表盘和审计页一打开就有内容 */
    private void seedAuditLogs(List<Agent> agents) {
        Random random = new Random(20261217L);
        String[] resources = {"weather.query", "knowledge.search", "crm.customer.read", "order.create", "payment.refund"};
        List<AuditLog> logs = new ArrayList<>();
        Instant now = Instant.now();

        for (int i = 0; i < 120; i++) {
            Agent agent = agents.get(random.nextInt(agents.size()));
            String resource = resources[random.nextInt(resources.length)];
            boolean denied = "payment.refund".equals(resource) || random.nextInt(10) == 0;

            AuditLog auditLog = new AuditLog();
            auditLog.setRequestId("req_seed" + String.format("%04d", i));
            auditLog.setAgentId(agent.getId());
            auditLog.setAgentName(agent.getName());
            auditLog.setKeyId("ak_demo_0" + (random.nextInt(3) + 1));
            auditLog.setResourceCode(resource);
            auditLog.setAction("invoke");
            auditLog.setHttpMethod("crm.customer.read".equals(resource) ? "GET" : "POST");
            auditLog.setPath("/gw/" + resource);
            auditLog.setClientIp("127.0.0.1");
            auditLog.setDecision(denied ? Decision.DENY : Decision.ALLOW);
            auditLog.setBlockedBy(denied ? "POLICY" : null);
            auditLog.setDenyReason(denied ? "命中禁止策略: 禁止任何 Agent 退款" : null);
            auditLog.setMatchedPolicyIds(denied ? "1" : "4");
            auditLog.setRiskLevel(RiskLevel.LOW);
            auditLog.setStatusCode(denied ? 403 : 200);
            auditLog.setLatencyMs(15L + random.nextInt(180));
            auditLog.setReqSize(64);
            auditLog.setRespSize(denied ? 120 : 320);
            auditLog.setReqSummary("{\"city\":\"Beijing\"}");
            auditLog.setRespSummary(denied ? "{\"code\":403,\"message\":\"命中禁止策略\"}" : "{\"result\":\"ok\"}");
            auditLog.setCreatedAt(now.minus(Duration.ofMinutes(random.nextInt(24 * 60)))
                    .truncatedTo(java.time.temporal.ChronoUnit.MILLIS));
            logs.add(auditLog);
        }
        // 演示数据也串进哈希链，这样一进控制台就能体验"防篡改校验"
        logs.forEach(log -> auditChainService.append(log, 1));
        auditLogRepository.saveAll(logs);

        RiskEvent event = new RiskEvent();
        event.setAgentId(agents.get(2).getId());
        event.setAgentName(agents.get(2).getName());
        event.setRuleCode("UNAUTHORIZED_ATTEMPT");
        event.setRiskLevel(RiskLevel.HIGH);
        event.setTitle("越权访问尝试");
        event.setDetail("运维自动化 Agent 尝试访问 crm.customer.read，被策略拒绝");
        event.setRequestId("req_seed0007");
        event.setResourceCode("crm.customer.read");
        event.setStatus(RiskEventStatus.OPEN);
        event.setCreatedAt(now.minus(Duration.ofHours(2)));
        riskEventRepository.save(event);
    }
}

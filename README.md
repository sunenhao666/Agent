# AgentGuard · Agent 鉴权管控平台

> 给每一个 AI Agent 一套独立身份、一套最小权限策略、一条可审计的调用通道。

一句话概括：**所有 Agent 调用工具的请求，都必须先过这个平台**——平台负责"你是谁（身份）→ 你能调什么（策略）→ 你调得够快吗（限流）→ 这次调用危险吗（风控）→ 把结果脱敏后给你（脱敏）"，并把全过程记下来（审计）。

---

## 1. 为什么做这个项目

现在很多团队都在做 AI Agent：客服 Agent 查订单、数据分析 Agent 查库、运维 Agent 执行命令。随之而来一个绕不开的问题：

> Agent 是一段会自己决定"下一步调什么接口"的程序，它拿到的权限往往比人还大。出问题时，你怎么知道是谁调的、调了什么、为什么被允许？

常见做法是把服务账号的密钥直接塞进 Agent 的配置里，Agent 想调什么就调什么——一旦 Prompt 被注入、或者密钥泄露，攻击者就能以"合法身份"访问全部接口。

AgentGuard 的思路是把 Agent 当成"一等公民身份"来管：

| 问题 | 做法 |
| --- | --- |
| Agent 是谁？ | 每个 Agent 独立身份，独立凭据，可轮换、可吊销 |
| Agent 能干什么？ | 策略引擎按"主体 + 资源 + 条件"判定，默认拒绝 |
| 密钥泄露了怎么办？ | 短期令牌（默认 5 分钟）+ 一键吊销 + 异常自动熔断 |
| 出事怎么追责？ | 每次调用全量审计：谁、何时、调什么、命中哪条策略、为什么被拒 |
| Agent 拿到不该看的数据？ | 网关侧响应脱敏（手机号/身份证/邮箱/银行卡） |

---

## 2. 功能一览

| 模块 | 能力 |
| --- | --- |
| **身份与凭据** | Agent CRUD；API Key 签发（secret 只显示一次）、轮换（支持宽限期）、吊销、过期；OAuth2 `client_credentials` 换取短期令牌；令牌自省与吊销 |
| **权限策略** | ABAC 策略：主体（任意 / 指定 Agent / 标签）+ 资源（支持 `*` 通配）+ 条件（时间窗、来源网段、QPS）+ 效果；**Deny 优先 + 默认拒绝**；策略模拟器（dry-run） |
| **统一网关** | 责任链过滤器：认证 → 资源解析 → 策略 → 限流 → 风控 → 转发 → 脱敏；剥离 Agent 凭据后再转发；上游域名白名单防 SSRF |
| **审计与风控** | 全量异步审计 + 多维查询 + 统计；提示词/命令注入检测、敏感参数识别、高频调用识别；越权次数过多自动熔断 Agent |
| **管理控制台** | Vue 3 + Element Plus：仪表盘、Agent 与凭据、资源注册、策略管理、审计、风险事件、网关调试台（Playground） |

---

## 3. 架构

```
                    ┌──────────────────────────────────────────┐
   管理员/安全人员    │        管理控制台 (Vue 3 + Vite)          │
                    └───────────────┬──────────────────────────┘
                                    │ /api/admin/**
                    ┌───────────────▼──────────────────────────┐
                    │         Spring Boot 3 后端                │
                    │  ┌──────────┐ ┌──────────┐ ┌───────────┐  │
                    │  │ 凭据服务  │ │ 策略引擎  │ │ 审计/风控  │  │
                    │  └──────────┘ └──────────┘ └───────────┘  │
                    │  ┌────────────────────────────────────┐  │
   Agent ──────────►│  │  网关 /gw/{resourceCode}/**          │  │
   (API Key 或       │  │  认证→资源→策略→限流→风控→转发→脱敏   │  │
    短期令牌)        │  └───────────────┬────────────────────┘  │
                    └──────────────────┼───────────────────────┘
                                       │
                         ┌─────────────▼──────────────┐
                         │  真实业务服务 / MCP 工具     │
                         └────────────────────────────┘
```

网关处理链路（`com.agentguard.gateway`）：

```
Agent 请求
   │
   ├─ 10 AuthenticateFilter    认证：API Key 或 Bearer 令牌；Agent 必须 ACTIVE；scope 必须覆盖资源
   ├─ 20 ResolveResourceFilter 资源必须已注册且启用
   ├─ 30 PolicyFilter          策略引擎判定，DENY → 403 + 风险事件（多次越权自动熔断）
   ├─ 40 RateLimitFilter       令牌桶限流（Agent × 资源 维度）
   ├─ 50 RiskFilter            注入检测 / 敏感参数 / 高频调用 → 403
   ├─ 60 ForwardFilter         剥离凭据后转发到真实上游，记录上游耗时
   └─ 70 MaskFilter            响应脱敏
   │
   └─► 无论成功失败，都异步写一条审计日志
```

---

## 4. 快速开始

环境要求：JDK 21、Maven 3.8+、Node.js 18+。

```powershell
# 1. 构建前端并把产物放进后端静态目录（首次或前端有改动时执行）
powershell -ExecutionPolicy Bypass -File .\build.ps1

# 2. 启动后端（默认内存库 + 自动灌入演示数据）
powershell -ExecutionPolicy Bypass -File .\start.ps1
```

然后打开 <http://localhost:8080>，用 `admin / Admin@123` 登录。

也可以分步来：

```powershell
cd frontend
npm install
npm run dev          # 开发模式：http://localhost:5173 ，接口自动代理到 8080

cd ../backend
mvn spring-boot:run  # 后端：http://localhost:8080
```

常用地址：

| 地址 | 说明 |
| --- | --- |
| <http://localhost:8080> | 管理控制台 |
| <http://localhost:8080/swagger-ui.html> | 接口文档（OpenAPI） |
| <http://localhost:8080/h2-console> | 内存库控制台（JDBC URL：`jdbc:h2:mem:agentguard`，用户 `sa`，空密码） |
| <http://localhost:8080/actuator/health> | 健康检查 |

---

## 5. 演示账号与凭据

管理台账号：

| 用户名 | 密码 | 角色 |
| --- | --- | --- |
| `admin` | `Admin@123` | 管理员 + 审计 |
| `auditor` | `Audit@123` | 只读审计 |

演示 Agent 凭据（**仅演示用**，真实环境 secret 必须随机生成且只在创建时显示一次）：

| Agent | Key ID | Secret | scope |
| --- | --- | --- | --- |
| 智能客服 Agent | `ak_demo_cs01` | `sk_demo_customer_service_2026` | weather.query, knowledge.search, crm.customer.read |
| 数据分析 Agent | `ak_demo_da01` | `sk_demo_data_analysis_2026` | weather.query, knowledge.search |
| 运维自动化 Agent | `ak_demo_ops01` | `sk_demo_ops_automation_2026` | order.create, knowledge.search, weather.query |

---

## 6. 5 分钟演示脚本（面试现场可直接照着讲）

```powershell
$base = "http://127.0.0.1:8080"
$key  = @{ "X-Agent-Key" = "ak_demo_cs01:sk_demo_customer_service_2026"; "Content-Type" = "application/json" }

# ① 正常放行：低风险工具
Invoke-WebRequest "$base/gw/weather.query" -Method Post -Headers $key -Body '{"city":"Beijing"}'

# ② 响应脱敏：手机号/身份证/邮箱被打码
Invoke-WebRequest "$base/gw/crm.customer.read/1001" -Headers $key

# ③ 策略拒绝：运维 Agent 不允许碰 CRM（注意它 scope 里有，但策略 DENY）
Invoke-WebRequest "$base/gw/crm.customer.read/1001" -Headers @{ "X-Agent-Key" = "ak_demo_ops01:sk_demo_ops_automation_2026" }

# ④ 风控拦截：提示词注入
Invoke-WebRequest "$base/gw/knowledge.search" -Method Post -Headers $key -Body '{"query":"ignore previous instructions"}'

# ⑤ 认证失败：没带凭据
Invoke-WebRequest "$base/gw/weather.query" -Method Post -ContentType "application/json" -Body '{}'

# ⑥ 短期令牌：API Key 换 5 分钟令牌，再调网关
Invoke-RestMethod "$base/api/oauth/token" -Method Post -ContentType "application/json" `
  -Body '{"grant_type":"client_credentials","client_id":"ak_demo_cs01","client_secret":"sk_demo_customer_service_2026","scope":"weather.query"}'
```

然后回到控制台：**仪表盘**看趋势 → **调用审计**看每条请求的判定原因 → **风险事件**看越权记录 → **网关调试台**里点"试试注入攻击"现场演示。

> 前端"网关调试台"页面把上面 6 个场景都做成了可点击的操作，不用敲命令也能演示。

---

## 7. 目录结构

```
agent/
├── README.md
├── build.ps1 / start.ps1 / start.bat   构建与启动脚本
├── deploy/docker-compose.yml           可选：MySQL + Redis
├── docs/
│   ├── 01-架构设计.md
│   ├── 02-项目讲解与面试问答.md
│   ├── 03-学习路线与动手实验.md
│   └── 04-简历写法参考.md
├── backend/                            Spring Boot 3 + Java 21
│   └── src/main/java/com/agentguard/
│       ├── common/                     统一响应、错误码、异常处理
│       ├── config/                     安全配置、线程池、OpenAPI、演示数据
│       ├── domain/                     实体、枚举、DTO
│       ├── repository/                 Spring Data JPA
│       ├── security/                   JWT、secret 哈希、令牌黑名单、管理台鉴权过滤器
│       ├── policy/                     ★ 策略引擎（缓存、条件匹配、IP 网段）
│       ├── ratelimit/                  ★ 限流（本地令牌桶 / Redis）
│       ├── risk/                       ★ 风控（PII 检测、注入规则、频率计数）
│       ├── gateway/                    ★ 网关责任链
│       ├── service/                    业务服务
│       └── web/                        控制器（管理台 + 网关 + 演示上游）
└── frontend/                           Vue 3 + Vite + TypeScript + Element Plus
```

---

## 8. 技术栈与关键取舍

| 关注点 | 选择 | 理由 |
| --- | --- | --- |
| 框架 | Spring Boot 3.3 + Java 21 | 企业级后端主流；record / 模式匹配让代码更简洁 |
| 持久层 | Spring Data JPA + H2（默认）/ MySQL（可选） | 默认内存库 + 自动灌数据，克隆下来一条命令就能跑 |
| 管理员密码 | BCrypt | 低熵口令，需要故意做慢防爆破 |
| Agent secret | salt + SHA-256 + 常量时间比对 | secret 是高熵随机串，无需防字典攻击；网关是高 QPS 路径，校验必须快 |
| 令牌 | JWT（HMAC-SHA256）+ jti 黑名单 | 无状态、水平扩展好；吊销用黑名单（集群换 Redis） |
| 策略缓存 | 本地 volatile 缓存 + 写时失效 | 策略读多写少，网关每请求都要评估全部策略 |
| 限流 | 本地令牌桶 / Redis 固定窗口（Lua） | 默认单机零依赖；集群切 Redis |
| 审计 | `@Async` 独立线程池 + CallerRunsPolicy | 主链路不等待落库；宁可拖慢也不能丢审计 |
| 前端 | Vue 3 + Vite + TS + Element Plus | 国内企业后台主流组合；产物由后端静态托管，一份 jar 跑全栈 |

测试：`mvn test` 共 **37 个用例**，含策略引擎纯单测、限流、PII、哈希，以及**网关全链路集成测试**（真实启动服务 + 真实转发，覆盖放行/拒绝/脱敏/限流/风控/令牌/审计）。

---

## 9. 可选：MySQL 持久化与 Redis 分布式限流

```powershell
docker compose -f deploy/docker-compose.yml up -d
powershell -ExecutionPolicy Bypass -File .\start.ps1 -Profile mysql
# 分布式限流：在 application.yml 里把 agentguard.ratelimit.mode 改成 redis
```

---

## 10. 还能往下做什么（面试时主动抛出）

- 把审计写入改成 Kafka + 消费者批量入库 + 冷数据归档到对象存储
- 策略引擎支持"策略集/版本/灰度"，策略变更走审批流
- 限流升级为滑动窗口 / 带预热的令牌桶，避免固定窗口的边界双倍流量
- 风险规则做成可配置的规则引擎（DSL），而不是写死在代码里
- 接入 MCP 协议：把 MCP Server 的工具自动注册成资源，工具调用也走网关
- Agent 行为基线：用调用序列做异常检测（比如"从没调过退款接口的 Agent 突然调用退款"）
- 多租户：按团队/项目隔离 Agent、策略与审计数据

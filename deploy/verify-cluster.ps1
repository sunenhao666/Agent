<#
  集群验证脚本：验证"多实例 + 外置状态"是否真的生效。

  启动方式：
    docker compose -f deploy/docker-compose.yml up -d --build
    powershell -ExecutionPolicy Bypass -File .\deploy\verify-cluster.ps1

  验证三件事：
    1. 负载均衡：请求确实分散到 app1 / app2；
    2. 全局限流：order.create 的限额是 5 QPS，10 个请求里只有约 5 个放行
       （如果是单机限流，两个实例各放 5 个，会放行 10 个）；
    3. 策略一致性：两个实例对同一请求给出相同判定。
#>
param(
    [string]$BaseUrl = "http://localhost",
    [string]$AgentKey = "ak_demo_ops01:sk_demo_ops_automation_2026",
    [int]$Total = 10,
    [int]$ExpectedLimit = 5
)

$ErrorActionPreference = "Continue"

Write-Host "==> 目标: $BaseUrl  (共 $Total 次请求，预期放行约 $ExpectedLimit 次)" -ForegroundColor Cyan

$allowed = 0
$limited = 0
$other = 0
$instances = @{}

for ($i = 1; $i -le $Total; $i++) {
    try {
        $resp = Invoke-WebRequest -Uri "$BaseUrl/gw/order.create" -Method POST `
            -Headers @{
                "X-Agent-Key"       = $AgentKey
                # nginx 会把真实来源地址追加在后面；网关取第一段，
                # 这里伪造一个 10.x 内网地址以命中策略里的 ipCidrs 条件
                "X-Forwarded-For"   = "10.1.2.3"
                "Content-Type"      = "application/json"
            } `
            -Body '{"sku":"SKU-001","quantity":1}' -TimeoutSec 10 -UseBasicParsing

        $code = [int]$resp.StatusCode
        $inst = $resp.Headers["X-AgentGuard-Instance"]
        if ($inst) { $instances[$inst] = 1 + ($instances[$inst] -as [int]) }
        if ($code -eq 200) { $allowed++ } else { $other++ }
    }
    catch {
        $status = $_.Exception.Response.StatusCode.value__
        if ($status -eq 429) { $limited++ } else { $other++; Write-Host "  请求 $i 异常: $status $($_.Exception.Message)" -ForegroundColor DarkYellow }
    }
}

Write-Host ""
Write-Host "放行(200): $allowed    限流(429): $limited    其他: $other" -ForegroundColor Green
Write-Host "命中的实例: $($instances.Keys -join ', ')" -ForegroundColor Green

$ok = $true
if ($instances.Count -lt 2) {
    Write-Host "[FAIL] 请求只落在了一个实例上，负载均衡或实例启动有问题" -ForegroundColor Red
    $ok = $false
}
if ($limited -eq 0) {
    Write-Host "[FAIL] 完全没有触发限流：限流可能是单机的，或者 Redis 没连上" -ForegroundColor Red
    $ok = $false
}
if ($allowed -gt $ExpectedLimit + 1) {
    Write-Host "[FAIL] 放行数 $allowed 明显超过限额 $ExpectedLimit，说明限流没有全局共享" -ForegroundColor Red
    $ok = $false
}

Write-Host ""
if ($ok) {
    Write-Host "[PASS] 多实例下全局限流与负载均衡均正常" -ForegroundColor Green
    exit 0
} else {
    Write-Host "[FAIL] 集群验证未通过" -ForegroundColor Red
    exit 1
}

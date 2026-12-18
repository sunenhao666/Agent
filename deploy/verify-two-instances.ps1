<#
  双实例验证脚本（本地起两个 JVM 实例，不经过 Nginx）。

  准备：
    docker-compose -f deploy/docker-compose.yml up -d mysql redis
    # 分别用 8081 / 8082 启动两个实例，且都打开 Redis 外置状态与策略广播
    #   AGENTGUARD_RATELIMIT_MODE=redis  AGENTGUARD_COUNTER_MODE=redis
    #   AGENTGUARD_BLACKLIST_MODE=redis   AGENTGUARD_POLICY_BROADCAST=true
    # 用 mysql profile 时还必须显式打开演示数据并设置 JWT 密钥（持久化环境默认都不再是"演示默认值"）：
    #   SPRING_PROFILES_ACTIVE=mysql
    #   AGENTGUARD_SEED_ENABLED=true
    #   AGENTGUARD_JWT_SECRET=<随机串>
    powershell -ExecutionPolicy Bypass -File .\deploy\verify-two-instances.ps1

  验证三件事（都是"单机实现会露馅"的场景）：
    A. 全局限流：两个实例交替打同一个资源，放行总数不超过限额；
    B. 策略广播：在 app1 改策略，app2 立刻生效（本地缓存被广播失效）；
    C. 令牌黑名单共享：在 app1 登出，app2 立刻拒绝同一个令牌。
#>
param(
    [string]$App1 = "http://127.0.0.1:8081",
    [string]$App2 = "http://127.0.0.1:8082",
    [string]$AdminUser = "admin",
    [string]$AdminPass = "Admin@123",
    [string]$OpsKey = "ak_demo_ops01:sk_demo_ops_automation_2026",
    [string]$CsKey = "ak_demo_cs01:sk_demo_customer_service_2026",
    [int]$Total = 10,
    [int]$ExpectedLimit = 5
)

$ErrorActionPreference = "Continue"
$script:failures = 0

function Invoke-Gw {
    param([string]$Base, [string]$Path, [string]$Key, [string]$Method = "GET", [string]$Body = $null, [string]$ForwardedFor = "10.1.2.3")
    $headers = @{ "X-Agent-Key" = $Key; "X-Forwarded-For" = $ForwardedFor }
    try {
        $params = @{
            Uri = "$Base$Path"; Method = $Method; Headers = $headers
            TimeoutSec = 10; UseBasicParsing = $true
        }
        if ($Body) { $params.Body = $Body; $params.ContentType = "application/json" }
        $resp = Invoke-WebRequest @params
        $content = $resp.Content
        # PowerShell 5.1 返回 byte[]，PowerShell 7 返回 string，两种都兼容
        if ($content -is [byte[]]) { $content = [System.Text.Encoding]::UTF8.GetString($content) }
        return [pscustomobject]@{
            Status   = [int]$resp.StatusCode
            Instance = $resp.Headers["X-AgentGuard-Instance"]
            Body     = $content
        }
    }
    catch {
        $status = [int]$_.Exception.Response.StatusCode.value__
        if ($status -notin 200, 403, 429) {
            Write-Host "    [warn] $Method $Base$Path -> $($_.Exception.Message)" -ForegroundColor DarkYellow
        }
        return [pscustomobject]@{ Status = $status; Instance = $null; Body = $_.Exception.Message }
    }
}

function Check {
    param([string]$Name, [bool]$Ok, [string]$Detail = "")
    if ($Ok) {
        Write-Host "[PASS] $Name  $Detail" -ForegroundColor Green
    }
    else {
        Write-Host "[FAIL] $Name  $Detail" -ForegroundColor Red
        $script:failures++
    }
}

# ---------- A. 全局限流 ----------
Write-Host "`n== A. 全局限流（限额 $ExpectedLimit QPS，交替打两个实例共 $Total 次）==" -ForegroundColor Cyan
$allowed = 0; $limited = 0; $instances = @{}
for ($i = 0; $i -lt $Total; $i++) {
    $base = if ($i % 2 -eq 0) { $App1 } else { $App2 }
    $r = Invoke-Gw -Base $base -Path "/gw/order.create" -Key $OpsKey -Method POST -Body '{"sku":"SKU-001","quantity":1}'
    if ($r.Instance) { $instances[$r.Instance] = 1 + ($instances[$r.Instance] -as [int]) }
    if ($r.Status -eq 200) { $allowed++ } elseif ($r.Status -eq 429) { $limited++ }
}
$dist = ($instances.GetEnumerator() | ForEach-Object { "$($_.Key)=$($_.Value)" }) -join ', '
Write-Host "  放行=$allowed  限流=$limited  实例分布=$dist"
Check "两个实例都参与了处理" ($instances.Count -ge 2)
Check "放行数不超过全局限额" ($allowed -le $ExpectedLimit) "(放行 $allowed / 限额 $ExpectedLimit；单机限流会放行 $($ExpectedLimit * 2))"
Check "确实触发了限流" ($limited -gt 0)

# ---------- B. 策略广播 ----------
Write-Host "`n== B. 策略广播（app1 改策略 -> app2 立即生效）==" -ForegroundColor Cyan
$loginBody = @{ username = $AdminUser; password = $AdminPass } | ConvertTo-Json
$login = Invoke-RestMethod -Uri "$App1/api/admin/auth/login" -Method POST -ContentType "application/json" -Body $loginBody
$token = $login.data.accessToken
$auth = @{ Authorization = "Bearer $token" }

$before = Invoke-Gw -Base $App2 -Path "/gw/weather.query" -Key $CsKey -Method POST -Body '{"city":"Beijing"}'
Check "改动前 app2 放行 weather.query" ($before.Status -eq 200) "(status=$($before.Status))"

$policyBody = @{
    name            = "verify-broadcast-deny"
    description     = "验证脚本临时策略，验证完会删除"
    priority        = 999
    effect          = "DENY"
    subjectType     = "ANY"
    resourcePattern = "weather.query"
    actions         = "invoke"
    enabled         = $true
} | ConvertTo-Json
$created = Invoke-RestMethod -Uri "$App1/api/admin/policies" -Method POST -ContentType "application/json" -Headers $auth -Body $policyBody
$policyId = $created.data.id
Start-Sleep -Milliseconds 500

$after = Invoke-Gw -Base $App2 -Path "/gw/weather.query" -Key $CsKey -Method POST -Body '{"city":"Beijing"}'
Check "app1 新增 DENY 策略后 app2 立刻拒绝" ($after.Status -eq 403) "(status=$($after.Status))"

Invoke-RestMethod -Uri "$App1/api/admin/policies/$policyId" -Method DELETE -Headers $auth | Out-Null
Start-Sleep -Milliseconds 500
$restored = Invoke-Gw -Base $App2 -Path "/gw/weather.query" -Key $CsKey -Method POST -Body '{"city":"Beijing"}'
Check "删除策略后 app2 恢复放行" ($restored.Status -eq 200) "(status=$($restored.Status))"

# ---------- C. 令牌黑名单共享 ----------
Write-Host "`n== C. 令牌黑名单共享（app1 登出 -> app2 拒绝同一令牌）==" -ForegroundColor Cyan
$me1 = Invoke-WebRequest -Uri "$App2/api/admin/agents?page=1&size=1" -Headers $auth -UseBasicParsing -TimeoutSec 10
Check "登出前 app2 接受该令牌" ([int]$me1.StatusCode -eq 200)

Invoke-RestMethod -Uri "$App1/api/admin/auth/logout" -Method POST -Headers $auth | Out-Null
Start-Sleep -Milliseconds 300

$afterLogout = 0
try {
    Invoke-WebRequest -Uri "$App2/api/admin/agents?page=1&size=1" -Headers $auth -UseBasicParsing -TimeoutSec 10 | Out-Null
    $afterLogout = 200
}
catch {
    $afterLogout = $_.Exception.Response.StatusCode.value__
}
Check "app1 登出后 app2 拒绝该令牌" ($afterLogout -eq 401) "(status=$afterLogout)"

Write-Host ""
if ($script:failures -eq 0) {
    Write-Host "全部通过：多实例 + 外置状态工作正常" -ForegroundColor Green
    exit 0
}
else {
    Write-Host "有 $($script:failures) 项未通过" -ForegroundColor Red
    exit 1
}

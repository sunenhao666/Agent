# 启动 AgentGuard（默认内存库 + 自动灌入演示数据）
# 用法（在项目根目录）：powershell -ExecutionPolicy Bypass -File .\start.ps1
# 可选参数：-Profile mysql  使用 MySQL 持久化（先启动 deploy/docker-compose.yml）
param(
    [string]$Profile = ""
)

$ErrorActionPreference = "Stop"
$root = Split-Path -Parent $MyInvocation.MyCommand.Path
$backend = Join-Path $root "backend"
$staticDir = Join-Path $backend "src\main\resources\static"

if (-not (Test-Path (Join-Path $staticDir "index.html"))) {
    Write-Host "未找到前端产物，先执行 build.ps1 ..." -ForegroundColor Yellow
    & (Join-Path $root "build.ps1")
}

$args = @("-f", (Join-Path $backend "pom.xml"), "spring-boot:run")
if ($Profile -ne "") {
    $args += "-Dspring-boot.run.profiles=$Profile"
}

Write-Host "==> 启动后端，浏览器打开 http://localhost:8080 （账号 admin / Admin@123）" -ForegroundColor Green
mvn @args

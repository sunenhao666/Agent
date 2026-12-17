# 一键构建：前端打包 + 产物拷入后端静态目录
# 用法（在项目根目录）：powershell -ExecutionPolicy Bypass -File .\build.ps1
$ErrorActionPreference = "Stop"
$root = Split-Path -Parent $MyInvocation.MyCommand.Path
$frontend = Join-Path $root "frontend"
$staticDir = Join-Path $root "backend\src\main\resources\static"

Write-Host "==> 1/3 安装前端依赖" -ForegroundColor Cyan
Push-Location $frontend
if (-not (Test-Path "node_modules")) {
    npm install
}

Write-Host "==> 2/3 构建前端" -ForegroundColor Cyan
npm run build

Write-Host "==> 3/3 拷贝到后端静态资源目录" -ForegroundColor Cyan
if (Test-Path $staticDir) {
    Remove-Item $staticDir -Recurse -Force
}
New-Item -ItemType Directory -Path $staticDir -Force | Out-Null
Copy-Item -Path (Join-Path $frontend "dist\*") -Destination $staticDir -Recurse -Force
Pop-Location

Write-Host "构建完成：现在可以运行 start.ps1 启动服务" -ForegroundColor Green

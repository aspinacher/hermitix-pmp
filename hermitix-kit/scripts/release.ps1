# scripts/release.ps1 —— hx 单文件发布脚本(P2 工作令 P2-kit 第 3 条,2026-11-18)。
# 用法(Windows PowerShell 5.1 或 pwsh):
#   .\scripts\release.ps1 -Version v0.1.0
# 行为:
#   [1/4] go build -trimpath -ldflags "-s -w -X hermitix-kit/internal/cmdutil.Version=<版本>" -o bin/hx.exe ./cmd/hx
#         (版本号经 -ldflags 注入;源码里 internal/cmdutil/version.go 是 dev 占位)
#   [2/4] bin/hx.exe --version 自证:必须回显注入的版本,否则退出 1
#   [3/4] zip 打包:hx.exe + hx.cmd + README.md → dist/hx-<版本>-windows-amd64.zip
#   [4/4] sha256 摘要 → dist/hx-<版本>-windows-amd64.zip.sha256
# 日志: .tmp/release-<时间戳>.log;退出码: 0 成功 / 1 构建或自证失败 / 2 环境缺失。
param(
    [string]$Version = "v0.1.0"
)
$ErrorActionPreference = "Stop"
$kitRoot = Split-Path -Parent $PSScriptRoot
Set-Location $kitRoot
$logDir = Join-Path $kitRoot ".tmp"
New-Item -ItemType Directory -Force -Path $logDir | Out-Null
$log = Join-Path $logDir ("release-{0}.log" -f (Get-Date -Format "yyyyMMdd-HHmmss"))

function Log([string]$msg) {
    Write-Host $msg
    Add-Content -Path $log -Value $msg -Encoding UTF8
}

Log "=== hx release: $Version ==="

# [0] 前置:go 在 PATH
if (-not (Get-Command go -ErrorAction SilentlyContinue)) {
    Log "FAIL: PATH 上找不到 go"
    exit 2
}

# [1/4] 单文件构建(CGO 关闭 + trimpath + 裁符号表,产物可直接搬走)
$env:CGO_ENABLED = "0"
$hxExe = Join-Path $kitRoot "bin\hx.exe"
$ldflags = "-s -w -X hermitix-kit/internal/cmdutil.Version=$Version"
Log ("[1/4] go build -trimpath -ldflags `"$ldflags`" -o bin/hx.exe ./cmd/hx")
& go build -trimpath -ldflags $ldflags -o $hxExe ./cmd/hx 2>&1 | Out-File -FilePath $log -Append -Encoding utf8
if ($LASTEXITCODE -ne 0) {
    Log "FAIL: go build 退出码 $LASTEXITCODE(明细见 $log)"
    exit 1
}

# [2/4] 版本自证
$verOut = (& $hxExe --version 2>&1 | Out-String).Trim()
Add-Content -Path $log -Value "hx --version => $verOut" -Encoding UTF8
if ($verOut -notlike "*$Version*") {
    Log "FAIL: bin/hx.exe --version 未回显 $Version(输出: $verOut)"
    exit 1
}
Log "[2/4] 版本自证通过: $verOut"

# [3/4] zip 打包(阶段目录:hx.exe + hx.cmd + README.md)
$zipName = "hx-$Version-windows-amd64.zip"
$distDir = Join-Path $kitRoot "dist"
$zipPath = Join-Path $distDir $zipName
New-Item -ItemType Directory -Force -Path $distDir | Out-Null
if (Test-Path $zipPath) { Remove-Item -Force $zipPath }
$stage = Join-Path $env:TEMP ("hx-release-" + [guid]::NewGuid().ToString("N"))
New-Item -ItemType Directory -Force -Path $stage | Out-Null
Copy-Item $hxExe $stage
Copy-Item (Join-Path $kitRoot "hx.cmd") $stage
Copy-Item (Join-Path $kitRoot "README.md") $stage
Compress-Archive -Path (Join-Path $stage "*") -DestinationPath $zipPath
Remove-Item -Recurse -Force $stage
Log ("[3/4] 打包完成: {0} ({1} KB)" -f $zipPath, [math]::Round((Get-Item $zipPath).Length / 1KB))

# [4/4] sha256
$hash = (Get-FileHash -Algorithm SHA256 -Path $zipPath).Hash
$hashFile = "$zipPath.sha256"
"$hash  $zipName" | Out-File -FilePath $hashFile -Encoding ascii
Log "[4/4] sha256: $hash"
Log "=== RELEASE OK: $zipPath (+ .sha256) ==="
exit 0

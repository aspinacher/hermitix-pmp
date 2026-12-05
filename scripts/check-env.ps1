# check-env.ps1 — 工程基线检查（PowerShell 平行入口）
#
# 与 scripts/check-env.sh 逐项对齐：dev-env 加载、基线文件存在性、Java 25、
# Node.js >= 22、scripts/ 下 .ps1 交付的 UTF-8 BOM 校验、RESULT 汇总与退出码。
#
# 用法（仓库根）：
#   powershell -NoProfile -ExecutionPolicy Bypass -File scripts\check-env.ps1
Set-StrictMode -Version Latest
$ErrorActionPreference = 'Stop'

$RepoRoot = Split-Path -Parent $PSScriptRoot
$Failed = 0

# 隔离工具链：JDK 25/Maven、统一临时目录；缺失即失败，不回落系统默认
try {
    . (Join-Path $PSScriptRoot 'dev-env.ps1')
}
catch {
    Write-Host 'FAIL  toolchain initialization'
    exit 1
}

$Required = @(
    'docs/01_需求文档/需求文档-v1.md'
    'docs/02_方案文档/解决方案-v1.md'
    'docs/02_方案文档/实施计划-v1.md'
    'hermitix-orbit/pom.xml'
    'hermitix-orbit/lockfile.json'
    'hermitix-web/package.json'
    'hermitix-web/package-lock.json'
)
foreach ($Item in $Required) {
    if (Test-Path -LiteralPath (Join-Path $RepoRoot $Item)) {
        Write-Host "PASS  $Item"
    }
    else {
        Write-Host "FAIL  $Item missing"
        $Failed++
    }
}

# dev-env 已按 JDK 25 解析（缺失即抛错），此处按实际版本号复核
$PreviousEap = $ErrorActionPreference
$ErrorActionPreference = 'Continue'
$JavaVersionText = & (Join-Path $env:JAVA_HOME 'bin/java.exe') -version 2>&1 | Out-String
$ErrorActionPreference = $PreviousEap
if ($JavaVersionText -match 'version "(\d+)') {
    $JavaMajor = $Matches[1]
}
else {
    $JavaMajor = 'unknown'
}
if ($JavaMajor -eq '25') {
    Write-Host 'PASS  Java 25'
}
else {
    Write-Host "FAIL  Java 25 (detected $JavaMajor)"
    $Failed++
}

$NodeVersionText = & node --version
if ($NodeVersionText -match '^v(\d+)') {
    $NodeMajor = [int]$Matches[1]
}
else {
    $NodeMajor = 0
}
if ($NodeMajor -ge 22) {
    Write-Host 'PASS  Node.js >= 22'
}
else {
    Write-Host "FAIL  Node.js >= 22 (detected $NodeVersionText)"
    $Failed++
}

# scripts/ 下交付的 .ps1 必须带 UTF-8 BOM：PS 5.1 对无 BOM 脚本按系统 ANSI 代码页解码，
# 非 ASCII 内容会被乱码化并吞换行、造成解析错位（2026-12-02 实测踩坑）。
foreach ($File in Get-ChildItem -LiteralPath $PSScriptRoot -Filter '*.ps1' -File) {
    $Head = [System.IO.File]::ReadAllBytes($File.FullName)[0..2]
    $HasBom = ($Head.Count -eq 3 -and $Head[0] -eq 0xEF -and $Head[1] -eq 0xBB -and $Head[2] -eq 0xBF)
    if ($HasBom) {
        Write-Host "PASS  UTF-8 BOM $($File.Name)"
    }
    else {
        Write-Host "FAIL  UTF-8 BOM $($File.Name)"
        $Failed++
    }
}

Write-Host "HERMITIX_TMP_DIR=$env:HERMITIX_TMP_DIR"
if ($Failed -eq 0) {
    Write-Host 'RESULT: PASS'
    exit 0
}
Write-Host "RESULT: FAIL ($Failed checks)"
exit 1
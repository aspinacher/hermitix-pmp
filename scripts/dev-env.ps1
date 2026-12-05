# Load an isolated Java 25 / Maven / Node development environment.
# Usage: . .\scripts\dev-env.ps1

Set-StrictMode -Version Latest
$ErrorActionPreference = 'Stop'

$HermitixRepoRoot = Split-Path -Parent $PSScriptRoot
$env:HERMITIX_TMP_DIR = if ($env:HERMITIX_TMP_DIR) { $env:HERMITIX_TMP_DIR } else { Join-Path $HermitixRepoRoot '.tmp' }
$env:TMP = $env:HERMITIX_TMP_DIR
$env:TEMP = $env:HERMITIX_TMP_DIR
$env:TMPDIR = $env:HERMITIX_TMP_DIR
$env:NODE_COMPILE_CACHE = if ($env:NODE_COMPILE_CACHE) { $env:NODE_COMPILE_CACHE } else { Join-Path $env:HERMITIX_TMP_DIR 'node-compile-cache' }
@('java', 'maven/repository', 'npm', 'node-compile-cache') | ForEach-Object {
    $null = New-Item -ItemType Directory -Force -Path (Join-Path $env:HERMITIX_TMP_DIR $_)
}

function Get-JavaMajor([string]$JdkPath) {
    $ReleaseFile = Join-Path $JdkPath 'release'
    if (-not (Test-Path -LiteralPath $ReleaseFile)) { return $null }
    $Raw = Get-Content -LiteralPath $ReleaseFile -Raw
    if ($Raw -match 'JAVA_VERSION="(\d+)') { return $Matches[1] }
    return $null
}

$JdkCandidates = @()
if ($env:HERMITIX_JDK_HOME) { $JdkCandidates += $env:HERMITIX_JDK_HOME }
if ($env:JAVA_HOME) { $JdkCandidates += $env:JAVA_HOME }
$JdkCandidates += Get-ChildItem -Path (Join-Path $HermitixRepoRoot '.tmp/toolchain/jdk-25*') -Directory -ErrorAction SilentlyContinue | ForEach-Object FullName
$JdkCandidates += Get-ChildItem -Path (Join-Path $HOME '.jdks/jdk-25*') -Directory -ErrorAction SilentlyContinue | ForEach-Object FullName
$JavaHome = $JdkCandidates | Where-Object { (Get-JavaMajor $_) -eq '25' } | Select-Object -First 1
if (-not $JavaHome) { throw 'JDK 25 not found; set HERMITIX_JDK_HOME' }

$MavenCandidates = @()
if ($env:HERMITIX_MAVEN_HOME) { $MavenCandidates += $env:HERMITIX_MAVEN_HOME }
$MavenCandidates += Get-ChildItem -Path (Join-Path $HermitixRepoRoot '.tmp/toolchain/apache-maven-*') -Directory -ErrorAction SilentlyContinue | ForEach-Object FullName
$MavenHome = $MavenCandidates | Where-Object { Test-Path -LiteralPath (Join-Path $_ 'bin/mvn.cmd') } | Select-Object -First 1
if (-not $MavenHome) {
    $MavenCommand = Get-Command mvn -ErrorAction SilentlyContinue
    if ($MavenCommand) { $MavenHome = Split-Path -Parent (Split-Path -Parent $MavenCommand.Source) }
}
if (-not $MavenHome) { throw 'Maven not found; set HERMITIX_MAVEN_HOME' }

$env:JAVA_HOME = $JavaHome
$env:MAVEN_HOME = $MavenHome
$env:MAVEN_USER_HOME = if ($env:MAVEN_USER_HOME) { $env:MAVEN_USER_HOME } else { Join-Path $env:HERMITIX_TMP_DIR 'maven' }
$env:HERMITIX_MAVEN_REPO = if ($env:HERMITIX_MAVEN_REPO) { $env:HERMITIX_MAVEN_REPO } else { Join-Path $env:MAVEN_USER_HOME 'repository' }
$env:MAVEN_OPTS = "$($env:MAVEN_OPTS) -Djava.io.tmpdir=$($env:HERMITIX_TMP_DIR)/java"
$env:npm_config_cache = if ($env:npm_config_cache) { $env:npm_config_cache } else { Join-Path $env:HERMITIX_TMP_DIR 'npm' }
$env:PATH = "$(Join-Path $JavaHome 'bin');$(Join-Path $MavenHome 'bin');$($env:PATH)"

Write-Host "JAVA_HOME=$($env:JAVA_HOME)"
Write-Host "MAVEN_HOME=$($env:MAVEN_HOME)"
Write-Host "HERMITIX_TMP_DIR=$($env:HERMITIX_TMP_DIR)"
$ErrorActionPreference = 'Continue'
& (Join-Path $JavaHome 'bin/java.exe') -version
$ErrorActionPreference = 'Stop'
& (Join-Path $MavenHome 'bin/mvn.cmd') -version
node --version
# npm 不在 PATH 时降级：本仓前端以 bundled node 直跑 tsc/vitest/vite（未 npm ci），
# npm 仅在使用包管理器时需要——缺失不阻塞工具链初始化（2026-12-05 check-env FAIL 定位后修复）。
if (Get-Command npm -ErrorAction SilentlyContinue) { npm --version } else { Write-Output "npm: not on PATH (degraded, frontend uses bundled node directly)" }

# hermitix-pmp 本地开发环境自举（PowerShell / Windows 原生 shell）
#
# 用法：
#   . .\scripts\dev-env.ps1          # 点号调用，在当前会话里生效
#   powershell -File .\scripts\dev-env.ps1
#
# JDK 25 解析优先级：
#   1) HERMITIX_JDK_HOME 环境变量（显式覆盖）
#   2) ~\.jdks\jdk-25* （本机 Temurin 25 默认位置）
#   3) JAVA_HOME 已经是 25 时沿用
#   4) 兜底：从 PATH 里的 java 反查其安装目录，且版本号为 25

Set-StrictMode -Version Latest
$ErrorActionPreference = 'Stop'

$TargetMajor = 25

function Get-JavaMajor([string]$JavaBin) {
    if (-not (Test-Path -LiteralPath $JavaBin)) { return $null }
    try {
        $raw = (& $JavaBin -version 2>&1 | Select-Object -First 1) -join ''
    } catch {
        return $null
    }
    if ($raw -match '"([^"]+)"') { $raw = $Matches[1] }
    if ($raw -match '^1\.') { return '8' }
    if ($raw -match '^(\d+)') { return $Matches[1] }
    return $null
}

function Resolve-HermitixJdk {
    # 1) 显式覆盖
    if ($env:HERMITIX_JDK_HOME) {
        $bin = Join-Path $env:HERMITIX_JDK_HOME 'bin/java.exe'
        if (-not (Test-Path -LiteralPath $bin)) {
            throw "HERMITIX_JDK_HOME='$env:HERMITIX_JDK_HOME' 下没有 bin/java.exe"
        }
        $major = Get-JavaMajor $bin
        if ($major -ne "$TargetMajor") {
            throw "HERMITIX_JDK_HOME='$env:HERMITIX_JDK_HOME' 是 Java $major，不是 $TargetMajor"
        }
        return $env:HERMITIX_JDK_HOME
    }

    # 2) ~\.jdks\jdk-25*
    $jdksRoot = Join-Path $HOME '.jdks'
    if (Test-Path -LiteralPath $jdksRoot) {
        $candidates = Get-ChildItem -LiteralPath $jdksRoot -Directory -Filter 'jdk-25*' -ErrorAction SilentlyContinue
        foreach ($c in $candidates) {
            $bin = Join-Path $c.FullName 'bin/java.exe'
            if ((Get-JavaMajor $bin) -eq "$TargetMajor") { return $c.FullName }
        }
    }

    # 3) JAVA_HOME 已经是 25
    if ($env:JAVA_HOME) {
        $bin = Join-Path $env:JAVA_HOME 'bin/java.exe'
        if ((Get-JavaMajor $bin) -eq "$TargetMajor") { return $env:JAVA_HOME }
    }

    # 4) PATH 里的 java 反查
    $onPath = Get-Command java -ErrorAction SilentlyContinue
    if ($onPath) {
        if ((Get-JavaMajor $onPath.Source) -eq "$TargetMajor") {
            return (Split-Path -Parent (Split-Path -Parent $onPath.Source))
        }
    }

    throw "找不到 JDK $TargetMajor；设置 HERMITIX_JDK_HOME=<jdk 路径> 后重试"
}

try {
    $JdkHome = Resolve-HermitixJdk
} catch {
    Write-Error "dev-env.ps1: $($_.Exception.Message)"
    exit 1
}

$env:JAVA_HOME = $JdkHome
$javaBinDir = Join-Path $JdkHome 'bin'
if (($env:PATH -split ';') -notcontains $javaBinDir) {
    $env:PATH = "$javaBinDir;$env:PATH"
}

Write-Host "dev-env.ps1: JAVA_HOME=$env:JAVA_HOME"
(& (Join-Path $JdkHome 'bin/java.exe') -version 2>&1 | Select-Object -First 1)

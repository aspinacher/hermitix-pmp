Set-StrictMode -Version Latest
$ErrorActionPreference = 'Stop'
$RepoRoot = Split-Path -Parent $PSScriptRoot
. (Join-Path $PSScriptRoot 'dev-env.ps1') | Out-Null
# 后端监听端口无代码兜底默认：缺 HERMITIX_PORT 显式失败（反硬编码纪律）
if (-not $env:HERMITIX_PORT) {
    throw 'HERMITIX_PORT must be set (backend server port)'
}
$Jar = Join-Path $RepoRoot 'hermitix-orbit/hermitix-app/target/hermitix-app-0.1.0-SNAPSHOT.jar'
if (-not (Test-Path -LiteralPath $Jar)) {
    throw 'Backend artifact missing; run scripts/mvnw.ps1 clean verify first'
}
& (Join-Path $env:JAVA_HOME 'bin/java.exe') `
  "-Djava.io.tmpdir=$($env:HERMITIX_TMP_DIR)" `
  -jar $Jar @args
exit $LASTEXITCODE

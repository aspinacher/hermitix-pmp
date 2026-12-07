# auth-slices.ps1 —— AUTH-01/03 + CORE-01 切片门禁（S1–S3；替代 auth-slice.ps1 的扩展口径）
# 覆盖：mvnw -o clean verify（全 reactor：core 60＋app 18 测试）
$ErrorActionPreference = "Stop"
$env:HERMITIX_TMP_DIR = if ($env:HERMITIX_TMP_DIR) { $env:HERMITIX_TMP_DIR } else { "D:\WorkSpace\hermitix-pmp\.tmp\mvn" }
New-Item -ItemType Directory -Force -Path $env:HERMITIX_TMP_DIR | Out-Null
$env:PATH = "D:\SoftWare\jdk\jdk-25.0.5.1+2\bin;" + $env:PATH
Push-Location "D:\WorkSpace\hermitix-pmp\hermitix-orbit"
try {
    & .\mvnw.cmd -o clean verify
    if ($LASTEXITCODE -ne 0) { throw "mvn verify FAILED rc=$LASTEXITCODE" }
    Write-Host "AUTH-SLICES-GATE: PASS (S1 AUTH-01 + S2 AUTH-03 + S3 CORE-01 offline clean verify)"
} finally {
    Pop-Location
}

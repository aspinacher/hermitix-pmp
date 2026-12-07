# build-auth-slice.ps1 —— AUTH-01 切片编译＋测试（BACKEND_READY 门禁口径；随交付入库，禁临时脚本）
$ErrorActionPreference = "Stop"
$env:HERMITIX_TMP_DIR = if ($env:HERMITIX_TMP_DIR) { $env:HERMITIX_TMP_DIR } else { "D:\WorkSpace\hermitix-pmp\.tmp\mvn" }
New-Item -ItemType Directory -Force -Path $env:HERMITIX_TMP_DIR | Out-Null
$env:PATH = "D:\SoftWare\jdk\jdk-25.0.5.1+2\bin;" + $env:PATH
Push-Location "D:\WorkSpace\hermitix-pmp\hermitix-orbit"
try {
    & .\mvnw.cmd -o clean verify
    if ($LASTEXITCODE -ne 0) { throw "mvn verify FAILED rc=$LASTEXITCODE" }
    Write-Host "AUTH-SLICE-GATE: PASS (offline clean verify)"
} finally {
    Pop-Location
}

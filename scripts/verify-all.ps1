# verify-all.ps1 — BASE-04 可复探证据流水线（PowerShell 平行入口）
#
# 与 scripts/verify-all.sh 逐条对齐：同一组四类本地门禁命令、同一证据契约
# （.evidence/run-<UTC>/ 下 <gate>.log ＋ summary.md/summary.json，字段一致）。
# 零漂移指纹与证据摘要由共享脚本单一实现（product/prototypes/tools/zero_drift.py、
# scripts/evidence_summary.py），两个入口不得各自复制逻辑。
#
# 用法（仓库根）：
#   powershell -NoProfile -ExecutionPolicy Bypass -File scripts\verify-all.ps1
#
# 边界（不提前宣称就绪）：
#   - MySQL 真库数据验收、契约对面（需前后端双边切片）、CI 平台与浏览器端到端流水线
#     依赖 BASE-02 外部环境与 Q-12 平台裁定，不在本流水线范围；
#   - 本流水线只证明「本地四门禁＋原型零漂移」可通过，不代表任何业务切片验收。
Set-StrictMode -Version Latest
$ErrorActionPreference = 'Stop'

# 日志编码确定化：python 在重定向时默认按 locale（cp936）写流，与 bash 入口（UTF-8）不一致；
# 统一走 UTF-8，使两入口的 <gate>.log 字节语义一致（供 CI 按 UTF-8 消费）。
$env:PYTHONUTF8 = '1'
$env:PYTHONIOENCODING = 'utf-8'

$RepoRoot = Split-Path -Parent $PSScriptRoot
$Verdict = 'PASS'
$GateRecords = New-Object System.Collections.Generic.List[string]

# 隔离工具链：JDK 25/Maven、统一临时目录；缺失即失败，不回落系统默认
try {
    . (Join-Path $PSScriptRoot 'dev-env.ps1')
}
catch {
    Write-Host "verify-all: dev-env 加载失败（工具链或临时目录未就绪）：$_"
    exit 1
}

$RunId = (Get-Date).ToUniversalTime().ToString('yyyyMMddTHHmmssZ')
$EvDir = Join-Path $RepoRoot ".evidence/run-$RunId"
try {
    $null = New-Item -ItemType Directory -Force -Path $EvDir
}
catch {
    Write-Host "verify-all: 无法创建证据目录 $EvDir"
    exit 1
}

$PreviousEap = $ErrorActionPreference
$ErrorActionPreference = 'Continue'
$HeadSha = & git -C $RepoRoot rev-parse HEAD 2>$null
$HeadExit = $LASTEXITCODE
$ErrorActionPreference = $PreviousEap
if ($HeadExit -ne 0 -or [string]::IsNullOrWhiteSpace($HeadSha)) { $HeadSha = 'unknown' }

$StartedAt = (Get-Date).ToUniversalTime().ToString('yyyy-MM-ddTHH:mm:ssZ')

# 每个 gate 一条 cmd 命令链（cd /d 固定仓库根、&& 语义、分组重定向到同一日志，退出码取末次失败命令）
function Invoke-Gate {
    param([string]$Name, [string]$CommandChain)
    $Log = Join-Path $EvDir "$Name.log"
    Write-Host "== $Name =="
    $Started = Get-Date
    & cmd /c "cd /d `"$RepoRoot`" && ($CommandChain) > `"$Log`" 2>&1"
    $Rc = $LASTEXITCODE
    $Duration = [int]((Get-Date) - $Started).TotalSeconds
    if (Test-Path -LiteralPath $Log) {
        Get-Content -LiteralPath $Log -Tail 3 -Encoding UTF8 | ForEach-Object { Write-Host "    $_" }
    }
    $script:GateRecords.Add("$Name rc=$Rc dur=$($Duration)s")
    if ($Rc -ne 0) {
        $script:Verdict = 'FAIL'
        Write-Host "    ↓ $Name 失败（完整日志 $Log），流水线阻断"
        Write-Summary
        Write-Host ""
        Write-Host "证据已落盘：$EvDir（判定 FAIL）"
        exit 1
    }
    Write-Host "    ↓ PASS（完整日志 $Log）"
}

function Write-Summary {
    & python (Join-Path $RepoRoot 'scripts/evidence_summary.py') $RunId $EvDir $Verdict $HeadSha $StartedAt @GateRecords
    if ($LASTEXITCODE -ne 0) {
        Write-Host "verify-all: 证据摘要写入失败"
        exit 1
    }
}

Write-Host "证据流水线启动：$RunId"
Invoke-Gate 'docs' 'python tools/doclint/delivery_gate.py && python tools/srclint/anti_hardcode.py && python tools/doclint/handoff_numbering.py && python tools/doclint/handoff_index.py --check && python tools/doclint/dgate.py
    python tools/doclint/standards_audit.py
    python tools/doclint/requirement_quality.py'
Invoke-Gate 'prototype' 'python product/prototypes/tools/build.py && python product/prototypes/tools/validate.py && python product/prototypes/tools/verify_output.py && python product/prototypes/tools/anchor_check.py && python product/prototypes/tools/design_audit.py
    python product/prototypes/tools/page_quality.py && python product/prototypes/tools/zero_drift.py'
Invoke-Gate 'frontend' 'cd hermitix-web && npm ci --no-audit --no-fund && npm run verify'
Invoke-Gate 'backend' 'cd hermitix-orbit && mvnw clean verify --no-transfer-progress'

Write-Summary
Write-Host ""
Write-Host "全部 gate PASS。证据已落盘：$EvDir"
Write-Host "判定：$Verdict（附 summary.md ／ summary.json）"
exit 0
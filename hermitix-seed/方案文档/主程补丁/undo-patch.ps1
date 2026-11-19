# undo-patch.ps1 - 从最新备份恢复 app.asar (需先完全退出 DeepSeek Harness)
$ErrorActionPreference = 'Stop'
$res = 'D:\SoftWare\DeepSeek Harness\resources'
$asar = Join-Path $res 'app.asar'
$running = Get-Process -Name 'DeepSeek Harness' -ErrorAction SilentlyContinue
if ($running) {
  $ids = ($running | Select-Object -ExpandProperty Id) -join ','
  Write-Output ('[中止] DeepSeek Harness 正在运行 (PID: ' + $ids + '), 请先完全退出。')
  exit 1
}
$baks = Get-ChildItem -LiteralPath $res -Filter 'app.asar.bak-*' | Sort-Object Name -Descending
if (-not $baks) {
  Write-Output '[中止] 没有找到任何 app.asar.bak-* 备份。'
  exit 1
}
$bak = $baks[0].FullName
Copy-Item -LiteralPath $bak -Destination $asar -Force
$h1 = (Get-FileHash -LiteralPath $bak -Algorithm SHA256).Hash
$h2 = (Get-FileHash -LiteralPath $asar -Algorithm SHA256).Hash
if ($h1 -ne $h2) {
  Write-Output '[失败] 恢复后哈希不一致, 请人工检查。'
  exit 1
}
Write-Output ('[完成] 已从 ' + $baks[0].Name + ' 恢复 app.asar (sha256 校验一致)。')

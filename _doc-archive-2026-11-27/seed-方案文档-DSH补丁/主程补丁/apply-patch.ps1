# apply-patch.ps1 - 退出 DeepSeek Harness 后应用主程补丁 (备份 -> 换档 -> 校验)
$ErrorActionPreference = 'Stop'
$res = 'D:\SoftWare\DeepSeek Harness\resources'
$asar = Join-Path $res 'app.asar'
$patched = Join-Path $res 'app-patched.asar'
$running = Get-Process -Name 'DeepSeek Harness' -ErrorAction SilentlyContinue
if ($running) {
  $ids = ($running | Select-Object -ExpandProperty Id) -join ','
  Write-Output ('[中止] DeepSeek Harness 正在运行 (PID: ' + $ids + ')。请先完全退出应用(含托盘), 再执行本脚本。')
  exit 1
}
if (-not (Test-Path -LiteralPath $patched)) {
  Write-Output '[中止] 找不到 app-patched.asar。请先运行 build-patched-asar.js 构建产物。'
  exit 1
}
$ts = Get-Date -Format 'yyyyMMdd-HHmmss'
$bak = Join-Path $res ('app.asar.bak-' + $ts)
Copy-Item -LiteralPath $asar -Destination $bak
Write-Output ('[备份] ' + $bak)
$j = Join-Path $res 'app-patched.asar.unpacked'
if (Test-Path -LiteralPath $j) {
  [System.IO.Directory]::Delete($j, $false)
  Write-Output '[清理] 已移除交叉验证用 junction (原 app.asar.unpacked 未动)'
}
Copy-Item -LiteralPath $patched -Destination $asar -Force
$h1 = (Get-FileHash -LiteralPath $patched -Algorithm SHA256).Hash
$h2 = (Get-FileHash -LiteralPath $asar -Algorithm SHA256).Hash
if ($h1 -ne $h2) {
  Copy-Item -LiteralPath $bak -Destination $asar -Force
  Write-Output '[失败] 换档后哈希不一致, 已自动回滚到备份。'
  exit 1
}
Write-Output '[完成] app.asar 已替换为补丁版。启动 DSH 后如异常, 运行 undo-patch.ps1 回滚。'
Write-Output '[提示] 待装的 0.2.2-rc.3 更新在其安装时会整体替换 app.asar, 本补丁届时被覆盖属预期。'

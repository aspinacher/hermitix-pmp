# verify-patch.ps1 - controlled crash-injection test: kill the host process,
# then confirm DSH survives and the host is restarted automatically.
# ONLY run AFTER apply-patch.ps1 (guarded by hash check below).
$ErrorActionPreference = 'Stop'
$res = 'D:\SoftWare\DeepSeek Harness\resources'
$asar = Join-Path $res 'app.asar'
$patched = Join-Path $res 'app-patched.asar'
if (-not (Test-Path -LiteralPath $patched)) {
  Write-Output '[abort] app-patched.asar not found.'
  exit 1
}
$h1 = (Get-FileHash -LiteralPath $asar -Algorithm SHA256).Hash
$h2 = (Get-FileHash -LiteralPath $patched -Algorithm SHA256).Hash
if ($h1 -ne $h2) {
  Write-Output '[abort] app.asar hash != patched hash: patch not applied (or an update replaced it). Run apply-patch.ps1 first.'
  exit 1
}
Write-Output '[ok] app.asar is the patched build.'
$procs = Get-CimInstance Win32_Process -Filter "Name='DeepSeek Harness.exe'"
$hosts = @($procs | Where-Object { $_.CommandLine -match 'dsh-desktop-host' })
$main = @($procs | Where-Object { $_.CommandLine -notmatch '--type=' -and $_.CommandLine -notmatch 'runner.js' -and $_.CommandLine -notmatch 'dsh-desktop-host' })
if ($hosts.Count -eq 0) { Write-Output '[abort] no running host process found.'; exit 1 }
if ($main.Count -eq 0) { Write-Output '[abort] no DSH main process found.'; exit 1 }
$mainId = $main[0].ProcessId
$target = $hosts[0]
Write-Output ('[act] taskkill host PID ' + $target.ProcessId + ' ; main PID ' + $mainId + ' must survive and relaunch the host.')
taskkill /F /PID $target.ProcessId | Out-Null
Start-Sleep -Seconds 5
$mainAlive5 = [bool](Get-Process -Id $mainId -ErrorAction SilentlyContinue)
Write-Output ('[5s] main alive: ' + $mainAlive5)
$newHost = $null
foreach ($i in 1..5) {
  Start-Sleep -Seconds 5
  $newHost = Get-CimInstance Win32_Process -Filter "Name='DeepSeek Harness.exe'" | Where-Object { $_.CommandLine -match 'dsh-desktop-host' -and $_.ProcessId -ne $target.ProcessId } | Select-Object -First 1
  if ($newHost) { break }
}
$mainStill = [bool](Get-Process -Id $mainId -ErrorAction SilentlyContinue)
if ($mainStill -and $newHost) {
  Write-Output ('[PASS] DSH survived; host relaunched as PID ' + $newHost.ProcessId + '. Crash isolation works.')
  exit 0
}
if (-not $mainStill) {
  Write-Output '[FAIL] main process died - isolation NOT effective. Check dsh-desktop logs, run undo-patch.ps1 if needed.'
  exit 1
}
Write-Output '[warn] main alive but no new host within 30s - check dsh-desktop logs.'
exit 2

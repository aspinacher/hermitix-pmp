# deploy-prototype.ps1 —— 原型静态产物部署到指定测试机（PowerShell 平行入口）
# 与 scripts/deploy-prototype.sh 逐条对齐：同构建、同 tar.gz 打包（禁 zip 反斜杠）、同远端解包、同在线验证。
# 用法：powershell -NoProfile -File scripts\deploy-prototype.ps1
$ErrorActionPreference = "Stop"
$RepoRoot = Split-Path -Parent $PSScriptRoot
$TargetHost = if ($env:HERMITIX_TEST_HOST) { $env:HERMITIX_TEST_HOST } else { "root@10.110.120.10" }
$RemoteDir = if ($env:HERMITIX_PROTO_DIR) { $env:HERMITIX_PROTO_DIR } else { "/data/prototype" }
$Port = if ($env:HERMITIX_PROTO_PORT) { $env:HERMITIX_PROTO_PORT } else { "18080" }
$Container = if ($env:HERMITIX_PROTO_CONTAINER) { $env:HERMITIX_PROTO_CONTAINER } else { "hermitix-prototype" }
$Py = if ($env:HERMITIX_PYTHON) { $env:HERMITIX_PYTHON } else { Join-Path $env:USERPROFILE ".dsh\dsh-runtimes\dsh-primary-runtime\dependencies\python\python.exe" }
if (-not (Test-Path -LiteralPath $Py)) { $Py = "python" }

# 1) 连通性前置（不可达即失败，不硬闯）
$null = ssh -o BatchMode=yes -o ConnectTimeout=8 $TargetHost "echo ok"
if ($LASTEXITCODE -ne 0) { Write-Host "deploy-prototype: 测试机不可达（AGENTS #11 指定机）"; exit 1 }

# 2) 本地重建（幂等；失败即中止，不部署旧产物冒充新）
& $Py (Join-Path $RepoRoot "product\prototypes\tools\build.py") | Out-Null
if ($LASTEXITCODE -ne 0) { Write-Host "deploy-prototype: 本地构建 FAIL"; exit 1 }
Write-Host "deploy-prototype: 本地构建 PASS"

# 3) 打包 tar.gz（禁 Compress-Archive 反斜杠路径：2026-12-06 假成功教训）
$Stamp = (Get-Date).ToUniversalTime().ToString("yyyyMMddTHHmmssZ")
$Tarball = Join-Path $RepoRoot (".tmp\prototype-" + $Stamp + ".tar.gz")
tar -czf $Tarball -C (Join-Path $RepoRoot "product\prototypes") index.html pages assets
$mb = [math]::Round((Get-Item $Tarball).Length / 1MB, 2)
Write-Host ("deploy-prototype: 打包 " + $mb + " MB")

# 4) 上传＋远端解包
$null = ssh -o BatchMode=yes $TargetHost "mkdir -p $RemoteDir"
scp -o BatchMode=yes $Tarball "${Host_}:$RemoteDir/" | Out-Null
if ($LASTEXITCODE -ne 0) { Write-Host "deploy-prototype: scp FAIL"; exit 1 }
$remoteName = Split-Path -Leaf $Tarball
$null = ssh -o BatchMode=yes $TargetHost "cd $RemoteDir && tar -xzf $remoteName && echo ok"

# 5) 容器就绪（volume 挂载即生效，无需重建）
$null = ssh -o BatchMode=yes $TargetHost "docker inspect $Container >/dev/null 2>&1 || docker run -d --name $Container -p $Port:80 -v ${RemoteDir}:/usr/share/nginx/html:ro nginx:alpine"

# 6) 在线验证（目标特征，禁只信 rc）
Start-Sleep -Seconds 2
$code = (ssh -o BatchMode=yes $TargetHost "curl -s -o /dev/null -w %{http_code} http://127.0.0.1:$Port/").Trim()
if ($code -ne "200") { Write-Host "deploy-prototype: FAIL 门户首页 HTTP $code (期望 200)"; exit 1 }
$pages = (ssh -o BatchMode=yes $TargetHost "ls $RemoteDir/pages/*.html | wc -l").Trim()
Write-Host ("deploy-prototype: PASS http://10.110.120.10:" + $Port + "/ HTTP 200 " + $pages + " 物理页在线")
Remove-Item -LiteralPath $Tarball -Force

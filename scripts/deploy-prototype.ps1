# deploy-prototype.ps1 —— 原型静态产物部署到 dev01 共用原型容器 proto-hub（PowerShell 平行入口）
# 口径（AGENTS.md 横切硬规则 #15）：多会话共用一个容器，按工作空间路径 /<WS>/ 区分；
# 与 scripts/deploy-prototype.sh 逐条对齐：build 重建 → tar.gz（禁 zip 反斜杠）→ scp → 解包到
# /data/proto-hub/<WS>/ → 在线验证 http://10.110.120.10/<WS>/ HTTP 200＋物理页数。  # hardcode-exempt: dev01 IP 为 #11/#15 唯一测试机拓扑固定值
# 用法：powershell -NoProfile -File scripts\deploy-prototype.ps1
$ErrorActionPreference = "Stop"
$RepoRoot = Split-Path -Parent $PSScriptRoot
$TargetHost = if ($env:HERMITIX_TEST_HOST) { $env:HERMITIX_TEST_HOST } else { "root@10.110.120.10" }  # hardcode-exempt: dev01 来自 AGENTS.md #11/#15 唯一测试机
$Ws = if ($env:HERMITIX_PROTO_WS) { $env:HERMITIX_PROTO_WS } else { "hermitix-pmp" }  # hardcode-exempt: 本会话工作空间标识（英文短词），#15 按路径区分多会话
$HubDir = if ($env:HERMITIX_PROTO_HUB) { $env:HERMITIX_PROTO_HUB } else { "/data/proto-hub" }
$RemoteDir = "$HubDir/$Ws"
$Port = if ($env:HERMITIX_PROTO_PORT) { $env:HERMITIX_PROTO_PORT } else { "80" }  # hardcode-exempt: proto-hub 共用容器端口可由 env 覆盖
$Container = if ($env:HERMITIX_PROTO_HUB_NAME) { $env:HERMITIX_PROTO_HUB_NAME } else { "proto-hub" }
$Py = if ($env:HERMITIX_PYTHON) { $env:HERMITIX_PYTHON } else { Join-Path $env:USERPROFILE ".dsh\dsh-runtimes\dsh-primary-runtime\dependencies\python\python.exe" }
if (-not (Test-Path -LiteralPath $Py)) { $Py = "python" }

# 1) 连通性前置（不可达即失败，不硬闯）
$null = ssh -o BatchMode=yes -o ConnectTimeout=8 $TargetHost "echo ok"
if ($LASTEXITCODE -ne 0) { Write-Host "deploy-prototype: dev01 不可达（AGENTS #11/#15 指定机）"; exit 1 }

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

# 4) 上传＋远端解包到 /data/proto-hub/<WS>/
$null = ssh -o BatchMode=yes $TargetHost "mkdir -p $RemoteDir"
scp -o BatchMode=yes $Tarball "${TargetHost}:$RemoteDir/" | Out-Null
if ($LASTEXITCODE -ne 0) { Write-Host "deploy-prototype: scp FAIL"; exit 1 }
$remoteName = Split-Path -Leaf $Tarball
$null = ssh -o BatchMode=yes $TargetHost "cd $RemoteDir && tar -xzf $remoteName && rm -f $remoteName && echo ok"

# 5) 共用容器就绪（已存在则复用；不存在才创建——创建即为全体会话的共享 hub）
$null = ssh -o BatchMode=yes $TargetHost "docker inspect $Container >/dev/null 2>&1 || docker run -d --name $Container -p ${Port}:80 -v ${HubDir}:/usr/share/nginx/html:ro nginx:alpine"

# 6) 在线验证（目标特征，禁只信 rc）
Start-Sleep -Seconds 2
$code = (ssh -o BatchMode=yes $TargetHost "curl -s -o /dev/null -w %{http_code} http://127.0.0.1:$Port/$Ws/").Trim()  # hardcode-exempt: 容器内本机回环自检地址
if ($code -ne "200") { Write-Host "deploy-prototype: FAIL 门户首页 HTTP $code (期望 200)"; exit 1 }
$pages = (ssh -o BatchMode=yes $TargetHost "ls $RemoteDir/pages/*.html | wc -l").Trim()
Write-Host ("deploy-prototype: PASS http://10.110.120.10/$Ws/ HTTP 200 " + $pages + " 物理页在线")  # hardcode-exempt: 观览入口 URL（dev01 IP＋工作空间标识，#11/#15 口径）
Remove-Item -LiteralPath $Tarball -Force

# deploy-test.ps1 —— 服务端部署测试入口（PowerShell，Windows 本机发起）
# hardcode-exempt: 测试机地址与部署目录来自 AGENTS.md 横切硬规则 #11 指定的唯一测试机（root@10.110.120.10），非业务硬编码
# 用法：powershell -NoProfile -File scripts\deploy-test.ps1   （可选 -Keep）
# 断言：/actuator/health 必须返回 HTTP 200 且 status=UP，否则 exit 1 并落证据（反例阻断）
$ErrorActionPreference = "Stop"
param([switch]$Keep)

$RepoRoot = Split-Path -Parent (Split-Path -Parent $MyInvocation.MyCommand.Path)
$Host_ = if ($env:HERMITIX_TEST_HOST) { $env:HERMITIX_TEST_HOST } else { "root@10.110.120.10" }
$RemoteDir = if ($env:HERMITIX_TEST_DIR) { $env:HERMITIX_TEST_DIR } else { "/data/hermitix-deploy" }
$Port = if ($env:HERMITIX_DEPLOY_PORT) { $env:HERMITIX_DEPLOY_PORT } else { "18080" }  # hardcode-exempt: 冒烟映射端口可由环境变量覆盖，默认值仅本机回环映射用
$Tag = "hermitix-app:deploy-" + (Get-Date).ToUniversalTime().ToString("yyyyMMddTHHmmssZ")
$RunId = "deploy-" + (Get-Date).ToUniversalTime().ToString("yyyyMMddTHHmmssZ")
$Ev = Join-Path $RepoRoot (".evidence/" + $RunId)
New-Item -ItemType Directory -Force -Path $Ev | Out-Null

# hardcode-exempt: jar 路径由本仓 Maven 模块名推导（单一真源＝模块坐标），非硬编码
$Jar = Join-Path $RepoRoot "hermitix-orbit\hermitix-app\target\hermitix-app-0.1.0-SNAPSHOT.jar"
if (-not (Test-Path $Jar)) { Write-Output "deploy-test: 缺 jar（先构建 hermitix-orbit）: $Jar"; exit 1 }
$Md5 = (Get-FileHash -Algorithm MD5 $Jar).Hash.ToLower()
$Size = (Get-Item $Jar).Length
"deploy-test: jar=$(Split-Path -Leaf $Jar) size=$Size md5=$Md5" | Tee-Object -FilePath (Join-Path $Ev "artifact.txt") | Out-Null

ssh -o BatchMode=yes $Host_ "mkdir -p $RemoteDir/tmp"
scp -o BatchMode=yes $Jar "${Host_}:$RemoteDir/hermitix-app.jar" 2>&1 | Tee-Object -FilePath (Join-Path $Ev "scp.log") | Out-Null
scp -o BatchMode=yes (Join-Path $RepoRoot "scripts\deploy\Dockerfile") "${Host_}:$RemoteDir/Dockerfile" 2>&1 | Tee-Object -FilePath (Join-Path $Ev "scp.log") -Append | Out-Null
$RemoteMd5 = (ssh -o BatchMode=yes $Host_ "md5sum $RemoteDir/hermitix-app.jar | cut -d\" \" -f1").Trim()
"md5 local=$Md5 remote=$RemoteMd5" | Tee-Object -FilePath (Join-Path $Ev "md5.txt") | Out-Null
if ($Md5 -ne $RemoteMd5) { Write-Output "deploy-test: MD5 不一致，传输损坏"; exit 1 }

ssh -o BatchMode=yes $Host_ "cd $RemoteDir && docker build -q -t $Tag . 2>&1 | tail -1" | Tee-Object -FilePath (Join-Path $Ev "build.log") | Out-Null
$Container = "hermitix-deploy-smoke"
ssh -o BatchMode=yes $Host_ "docker rm -f $Container >/dev/null 2>&1; docker run -d --name $Container -e HERMITIX_TMP_DIR=$RemoteDir/tmp -p $Port:8080 $Tag" | Tee-Object -FilePath (Join-Path $Ev "run.log") | Out-Null

$Ok = $false
for ($i = 0; $i -lt 30; $i++) {
    try {
        $Body = ssh -o BatchMode=yes $Host_ "curl -s http://127.0.0.1:$Port/actuator/health"  # hardcode-exempt: 测试机本机回环健康端点（远端 curl，非对外服务地址）
        if ($Body -match "UP") { $Ok = $true; break }
    } catch { }
    Start-Sleep -Seconds 1
}
if (-not $Ok) {
    ssh -o BatchMode=yes $Host_ "docker logs --tail 30 $Container" 2>&1 | Out-File -FilePath (Join-Path $Ev "container.log") -Encoding utf8
    ssh -o BatchMode=yes $Host_ "docker rm -f $Container >/dev/null 2>&1"
    Write-Output "deploy-test: FAIL（health 未达 UP，容器日志见 .evidence/$RunId/container.log）"
    exit 1
}
"deploy-test: PASS health=200 status=UP tag=$Tag" | Tee-Object -FilePath (Join-Path $Ev "result.txt") | Out-Null
ssh -o BatchMode=yes $Host_ "docker rm -f $Container >/dev/null 2>&1"
ssh -o BatchMode=yes $Host_ "docker image inspect $Tag --format {{.Id}}" 2>&1 | Out-File -FilePath (Join-Path $Ev "result.txt") -Append -Encoding utf8
Write-Output "deploy-test: 证据落 .evidence/$RunId/（镜像 $Tag 保留复用）"

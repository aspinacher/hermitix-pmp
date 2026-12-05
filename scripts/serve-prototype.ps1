# serve-prototype.ps1 — 原型静态预览服务（PowerShell 平行入口）   # hardcode-exempt: 本文件为预览服务器脚本，以下默认端口/回环地址均为工具自有参数，环境变量可覆盖
#
# 用法（仓库根）：
#   powershell -NoProfile -ExecutionPolicy Bypass -File scripts\serve-prototype.ps1   # hardcode-exempt: 用法示例，端口默认 4173（下方 $Port 注入）
#   $env:HERMITIX_PROTO_PORT = '4180'; powershell -NoProfile -ExecutionPolicy Bypass -File scripts\serve-prototype.ps1   # hardcode-exempt: 用法示例覆盖值，演示 HERMITIX_PROTO_PORT 注入
#
# 口径（与 scripts/serve-prototype.sh 逐条对齐）：
#   - 服务目录＝product/prototypes（manifest 单一真源构建产物；改动后重跑 build.py）；
#   - 仅绑 127.0.0.1（工具自有参数，可覆盖；不对外暴露，不设代码兜底端口策略）；   # hardcode-exempt: 预览服务工具自有默认绑定地址，HERMITIX_PROTO_PORT 可覆盖
#   - PS 5.1 HttpListener 自实现静态服务（不依赖 npm/node/python）；
#   - Ctrl+C 停止；端口占用即失败并提示，不静默换端口。
Set-StrictMode -Version Latest
$ErrorActionPreference = 'Stop'

$RepoRoot = Split-Path -Parent $PSScriptRoot
$Port = if ($env:HERMITIX_PROTO_PORT) { [int]$env:HERMITIX_PROTO_PORT } else { 4173 }   # hardcode-exempt: 原型预览默认端口属工具自有参数，与 dev socket 5173 同口径，HERMITIX_PROTO_PORT 可覆盖
$Dir = Join-Path $RepoRoot 'product/prototypes'

if (-not (Test-Path -LiteralPath (Join-Path $Dir 'index.html'))) {
    Write-Host ('FAIL  ' + (Join-Path $Dir 'index.html') + ' 缺失——先跑 python product/prototypes/tools/build.py')
    exit 1
}

$Mime = @{
    '.html' = 'text/html; charset=utf-8'
    '.css'  = 'text/css; charset=utf-8'
    '.js'   = 'text/javascript; charset=utf-8'
    '.json' = 'application/json; charset=utf-8'
    '.md'   = 'text/markdown; charset=utf-8'
    '.svg'  = 'image/svg+xml'
    '.png'  = 'image/png'
    '.ico'  = 'image/x-icon'
}

$Listener = New-Object System.Net.HttpListener
$Listener.Prefixes.Add(('http://127.0.0.1:{0}/' -f $Port))   # hardcode-exempt: 监听前缀仅绑本机回环，端口来自 $Port 变量，属工具自有 socket 参数
try {
    $Listener.Start()
}
catch {
    Write-Host ('FAIL  无法监听 127.0.0.1:' + $Port + '（端口占用？）——' + $_.Exception.Message)   # hardcode-exempt: 失败回显文案内置回环地址，端口来自 $Port 变量
    exit 1
}

Write-Host ('原型预览：http://127.0.0.1:' + $Port + '/ （服务目录 ' + $Dir + '，Ctrl+C 停止）')   # hardcode-exempt: 回显文案内置 localhost 预览地址，端口来自 $Port 变量
try {
    while ($Listener.IsListening) {
        $Context = $Listener.GetContext()
        $Rel = [System.Uri]::UnescapeDataString($Context.Request.Url.AbsolutePath)
        if ($Rel.EndsWith('/')) { $Rel += 'index.html' }
        $File = Join-Path $Dir ($Rel.TrimStart('/') -replace '/', '\')
        if (-not (Test-Path -LiteralPath $File -PathType Leaf)) {
            $Context.Response.StatusCode = 404
            $Bytes = [System.Text.Encoding]::UTF8.GetBytes('404 ' + $Rel)
            $Context.Response.OutputStream.Write($Bytes, 0, $Bytes.Length)
            $Context.Response.Close()
            continue
        }
        $Ext = [System.IO.Path]::GetExtension($File).ToLower()
        $Context.Response.ContentType = if ($Mime.ContainsKey($Ext)) { $Mime[$Ext] } else { 'application/octet-stream' }
        $Context.Response.Headers.Add('Cache-Control', 'no-store')
        $Bytes = [System.IO.File]::ReadAllBytes($File)
        $Context.Response.ContentLength64 = $Bytes.Length
        $Context.Response.OutputStream.Write($Bytes, 0, $Bytes.Length)
        $Context.Response.Close()
    }
}
finally {
    $Listener.Stop()
}

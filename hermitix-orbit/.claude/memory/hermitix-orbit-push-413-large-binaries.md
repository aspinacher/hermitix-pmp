---
name: hermitix-orbit-push-413-large-binaries
description: 推送 400+ 提交时 Gitee 报 HTTP 413——因 tools/bin 下第三方大包入库（2026-11-11 已解除：第三方包移出入库）
metadata:
  node_type: memory
  type: project
---

**2026-11-11 状态：根因已解除**——第三方发行包不再入库（commit `ea9c866c`，`tools/bin` 只留 `hermitix-orbit-tool.exe`）；本条保留作「为什么」与再犯时怎么查。

本仓 `tools/bin/` 下的第三方大包**是入库的**（logstash 三份共 1.4 GB、JDK 183 MB、JMeter 86 MB、
filebeat / packetbeat / otelcol / obi / chaosblade 各几十 MB）。本地 `main` 长期领先 `origin/main`
数百个提交时，一次 push 的 pack 可达 **2.6 GB**，Gitee 返回 **HTTP 413**
（`RPC failed; curl 22 The requested URL returned error: 413`）。

**Why**：413 是**传输层**限制（单次 HTTP 请求体），不是鉴权或权限问题——看到它别去查 token/权限，
先估包大小：`git rev-list --objects origin/main..HEAD | git cat-file --batch-check='%(objectsize:disk)'`。
`http.postBuffer` 默认偏小，调大后改走 chunked 传输，是首选解法。

**How to apply**：推之前先估包大小；超过几百 MB 就先
`git config http.postBuffer 1048576000 && git config http.lowSpeedLimit 0 && git config http.lowSpeedTime 999999`
再推（低速率超时必须关，否则 2.6 GB 传输会被中途掐断，症状同样是「hung up unexpectedly」）。
实在推不动再考虑分批推（按提交区间分几次 push）或改走 SSH 传输。
⚠️ 推大包很慢，**用后台任务跑**并轮询，别在前台等超��时（见 [[hermitix-orbit-output-location-and-background]]）。

---
name: hermitix-orbit-traceid-backend
description: "TID（traceId）由后端生成、前端不自造；且失败请求必须记日志，否则「复制 TID → 检索日志」闭环是断的"
metadata:
  node_type: memory
  type: feedback
---

**规则：traceId（TID）由后端权威生成，前端不得自造。**

**Why**：原实现里前端自造 UUID 随 `X-Request-Id` 发出、后端照单沿用——页面显示的 TID 与服务端日志
**无任何对应**，用户拿它检索**必然落空**（真实踩坑）。且平台**根本不按请求打日志**，所以即便后端生成，
「复制 TID → 检索」也查不到——**必须配失败请求日志**才有意义。

**How to apply**：
- 后端 `TraceContext`：每请求一律自生成 UUID，**不沿用**入站 `X-Request-Id` / `traceparent`。
- 前端：**不发送** `X-Request-Id`、不 `crypto.randomUUID`；错误只认后端回写的 `X-Request-Id`。
  **纯客户端错误**（网络异常、渲染崩溃）没有服务端请求 → **如实只显示消息，不伪造 TID**（见 `shared/src/error.tsx`）。
- `RequestHandler`：失败请求（信封 `code != 0`）记一条带 TID 的日志（5xx/1007→WARN、其余 INFO、未认证 1002 跳过）；
  成功不记。排查带 TID 的报错：后端错误 → 日志按 TID 能查到；纯前端崩溃 → 日志里没有，看 F12。

关联：[[hermitix-orbit-build-env]]、[[hermitix-orbit-data-stack]]。

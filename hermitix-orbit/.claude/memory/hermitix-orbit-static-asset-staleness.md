---
name: hermitix-orbit-static-asset-staleness
description: 前端改完 npm run build 不会热替换——跑着的是 jar 里那份打包时 assets；构建指纹挡不住「两端同一份旧 assets」，2026-11-09 起 deploy/package 已自动跑前端构建
metadata:
  node_type: memory
  type: feedback
---

改完前端要在浏览器里验时：`npm run build` 只更新 `app/backend/src/main/resources/static/`，
**已在跑的服务提供的是 jar 里那份打包时的 assets**。build 完直接刷新页面，看到的还是旧代码——会误判「修复无效」。

**Why**：2026-10-17 验「动作库菜单无图标」连踩两次：先看到图标正常（其实 jar 里是旧包），再把修复撤掉想证因果、
页面仍正常——差点得出「缺陷不存在」的错误结论。2026-11-09 做主题（暗色）时**又踩一次**：
e2e 报「用户菜单缺外观入口」，根因就是产物没重建。

**How to apply**（**2026-11-09 起改了流程**）：前端改动 →
**`tools/bin/hermitix-orbit-tool.exe build_frontend`**（或直接 `deploy` / `package`——它们**已自动**跑前端构建）→
**重启服务** → 再进浏览器看。判断当前页面跑的是哪份：
`curl -s localhost:PORT/ | grep -o 'assets/index-[A-Za-z0-9_-]*\.js'`，再 `ls app/backend/src/main/resources/static/assets/` 对得上才是新构建。

**2026-11-09 的更正（重要）**：此前 **`deploy` / `mvn package` 都不跑 Vite**——前端不进构建链，
必须**先手动 `npm run build`**，否则打进 jar 的是仓库里那份旧 `static/`。
**`deploy` 的构建指纹核对挡不住这个**：它只比「容器跑的 jar」与「宿主刚构建的 jar」是否一致，
而两者用**同一份旧 assets**，照样一致通过（指纹通过、浏览器里却是旧按钮）。
**现在 `deploy` / `package` 都先跑前端构建**（新增 `build_frontend` 任务）⇒ 这条老坑**已从流程上堵住**；
但**手工 `mvn package` 仍不跑前端**——直接用 Maven 时要自己先 `build_frontend`。
最快的自查：`ls -la app/backend/src/main/resources/static/assets/ | head` —— 时间戳早于源码改动，就是没 rebuild。

前端零外链同族教训见 [[hermitix-orbit-vditor-offline-assets]]。

关联：[[hermitix-orbit-build-env]]、[[working-honesty-and-hygiene]]、[[hermitix-orbit-frontend-verification]]、[[hermitix-orbit-output-location-and-background]]。

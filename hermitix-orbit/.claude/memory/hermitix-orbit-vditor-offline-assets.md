---
name: hermitix-orbit-vditor-offline-assets
description: "Vditor 默认从 unpkg 拉运行时资源，内网部署必须自托管（否则编辑器初始化挂起、长文本框报错遍地）"
metadata:
  node_type: memory
  type: project
---

`vditor` 默认 `cdn: 'https://unpkg.com/vditor@<version>'`，开编辑器时会去公网拉 i18n / lute / 图标 / 主题。
**拦掉 CDN 后编辑器根本渲染不出来**；且内网里这类请求是**挂起等超时**（不是立刻失败），把「Vditor 异步初始化
还没完、React 已卸载 → cleanup 踩空」的竞态放大成**常态报错**（表现为「很多长文本框报 Cannot read of undefined」）。

**已自托管**：`VditorEditor` 设 `cdn: '/vditor'`，`vite.config.ts` 的 `vditorAssets()` 把 `node_modules/vditor/dist`
拷进产物（跳过 mathjax/mermaid 等约 18M 预览增强引擎）。回归护栏 `e2e/markdown-editor-offline.mjs`：断言**零第三方域名请求**。

**排错教训**：「只在客户环境出现」的前端问题，**先把外链拦住再说**——我一开始复现不了，是因为开发机能连外网；
用 Playwright `page.route('**://unpkg.com/**', abort)` 才复现。

关联：[[hermitix-orbit-static-asset-staleness]]、[[hermitix-orbit-build-env]]。

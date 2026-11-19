---
name: hermitix-orbit-frontend-verification
description: "验 hermitix-orbit 前端的三个必跑项（合一）：改 props/签名后必跑 npm run typecheck（deploy 会把错产物打进去）、e2e 断言按实际文案写、列表接口形状不统一（裸数组 vs {list,total}）；另附中文输入法 IME key=undefined 与错误弹窗是 DOM 非 console"
metadata:
  node_type: memory
  type: feedback
---

改 hermitix-orbit 前端，**三道必跑项**加一条 IME 坑。共性是：不看清楚就会得出「坏了 / 没坏」的错误结论。

## 1. `npm run typecheck` 是必跑项（不能只跑 `mvn test` + deploy）

**Why（S-160）**：重设了 `PerfPlanEditor` 的 props 却漏改调用点，`PerfScenarioEditor.tsx` 报
`TS2322 Property 'seedScenarioId' does not exist … Did you mean 'seedSceneId'?`。那次交付的验证记录写
「typecheck 绿」**与实际不符**（实际是漏跑了），**门禁红了整整一个周期没人发现**。Java 侧全绿给了虚假的安全感——
**TS 的类型错误只在 typecheck 现形，deploy 照样能把旧的 / 错的产物打进去**。

```bash
# 在 app/frontend 下
npm run typecheck     # 改 props/签名/类型后必跑；判定「真绿」= 完全无 error 行
npm run build         # typecheck 通过后再跑；chunk >500kB 告警是存量，不是错误
```

## 2. e2e 断言按**实际文案**写，别按理想文案写

**Why**：同轮写 e2e 时按「新建测试编排」写断言，实际弹窗标题是「场景编排」（S-135 已改名）；又按「脚本行在编排里」
写断言，实际块是**场景**（脚本在「场景设计」页定义）——三个断言假失败，白跑一轮。

**How to apply**：断言 UI 前**先 grep 组件里的真实文案 / DOM 结构**（`title=`、`placeholder=`、`Tag` 内容）再写。
用 `page.locator('.ant-modal').first().innerText()` 打出实际文本是最快的校准。
**假失败要当场判断**是「产品坏了」还是「我的断言写错了」，别一律当缺陷报上去。

## 3. 列表接口 `data` 形状不统一——**取数前先确认该接口实际形状**

细则见专篇 [[hermitix-orbit-list-endpoint-shape]]。一句话：**同名同用途的接口未必同形状**
（有的回 `{list,total}`、有的回裸数组），契约靠读实现、不靠记忆里的模板。

## 4. 中文输入法（IME）与 e2e 的坑

**根因（S-11，修于 `672ec50c`）**：`MenuSearch` 有个挂在 **window 上的全局 `keydown` 监听**，
直接写 `event.key.toLowerCase()`——**真实中文输入法合成期会发出 `event.key` 为 undefined 的 keydown**，
于是用户在**任何**输入框敲中文都抛 `Cannot read properties of undefined`。修：`(event.key ?? '').toLowerCase()`。

**最值钱的一条**：**Playwright / CDP 的按键事件几乎总带 `key`**（`pressSequentially` / `insertText` / `press` 都会补），
所以「敲中文」**触发不了**这个崩溃。要复现必须**手动派发缺字段的 keydown**：
`await page.evaluate(() => window.dispatchEvent(new Event('keydown')))`（已固化为护栏 `e2e/menu-search.mjs`）。

**通用教训**：① 任何**全局**键盘监听，`event.key` / `event.code` 一律兜底；
② 测「输入中文」类缺陷别指望 keystroke 级 API；
③ **业务错误弹窗是 DOM 节点**（`showError` → antd toast），**不是 console 日志**——自动化取错误应盯 DOM
（MutationObserver）或解析响应体（业务错误是 HTTP **200** + `code≠0`）。

关联：[[hermitix-orbit-static-asset-staleness]]、[[hermitix-orbit-verify-deployed-artifact]]、[[working-honesty-and-hygiene]]。

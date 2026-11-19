---
name: cc-switch-vs-deepseek-harness
description: 环境事实——本机 Claude Code 走 CC Switch 代理（127.0.0.1:15721）；DeepSeek Harness 是另一个独立 Electron 应用，两者不是一回事
metadata:
  type: feedback
---

用户说"DeepSeek Harness"时，指的是 `D:\SoftWare\DeepSeek Harness`（Electron 桌面应用，应用版本 0.2.1-rc.5，内置 NSIS 卸载器），
**不是** `D:\SoftWare\CC Switch`（即 `cc-switch.exe`，本机 `~/.claude/settings.json` 里 `ANTHROPIC_BASE_URL=http://127.0.0.1:15721` 指向的那个本地代理）。

**Why**：2026-11-04 用户让"彻底卸载 DeepSeek Harness"，我把它误判成 CC Switch 代理，先改了 `settings.json`
里若干 `ANTHROPIC_*_MODEL_NAME`（值形如 `deepseek-ai/deepseek-v4.1-flash`）。用户当场纠正：
「我说的是 DeepSeek Harness，为什么要动 cc switch」——那些 model 名是 **CC Switch 的模型路由配置**，与 DeepSeek Harness 应用无关。

**How to apply**：
- 用户提到某个软件名时，先按名字在磁盘上定位**同名的安装目录/卸载项**，而不是从 settings.json 里的关键字倒推。
- 卸载某个应用时**只动该应用自己的文件与注册项**，不要顺手改 `~/.claude/settings.json` 或 CC Switch 的配置；不确定就先问。
- 判断"这个环境里的 X 是什么"时：`ANTHROPIC_BASE_URL` 指向的 15721 是 **CC Switch**；DeepSeek 相关 model 名只是经过该代理的**模型标识**，不证明装了 DeepSeek 的桌面应用。

---
name: platform-tag-gap-hides-in-two-ways
description: 平台相关代码的腐烂有两种形态——缺 build tag 让另一平台编不过，和平台合约零执行覆盖
metadata:
  type: feedback
---

平台相关代码(`//go:build windows`)有两个方向的腐烂，
**"GOOS 交叉编译通过"只挡得住第一个**：

| 形态 | 症状 | 谁抓得到 |
|---|---|---|
| A. 缺 build tag | 另一平台 `go vet ./...` 编译失败 | `GOOS=linux go vet ./...` |
| B. 合约零执行覆盖 | 另一平台的实现**编译过但从没跑过** | 只能靠有人真在那平台跑测试 |

**Why:** 2026-11-10 两件事连着撞上。
A：三个插件测试用 `pluginDriver`（只存在于 `plugin_windows.go`）却没加 tag，
`GOOS=linux go vet ./...` 失败——但 `build.py cross` 只编生产代码，
所以这个断裂从 docs/19 §6.1 修完之后一直活着。后果不是少跑几个测试，
是**插件契约在 linux 上一条测试都跑不了**，谁跑 `test.py` 整個包直接红，
看起来像功能坏了。

B：`internal/tray` 的 `!windows` stub（`Supported()=false`、
`Run()=ErrUnsupported`）编译通过、**从没被执行**，而 `cmdGui` 恰好依赖它做
"不支持时明确报错、不静默降级"。

**How to apply:**
- A 的防线是命令，写进工具链就不忘：
  `tools/build/build.py cross` 现在会多做一步 `GOOS=linux go vet ./...`
  （`vet` 含测试代码，`build` 不含——这正是 A 能藏住的原因）。
- B 的防线是"给另一平台的 stub 写测试"，并且**要如实说它跑没跑过**。
  我在本机没有能执行 linux ELF 的环境（WSL 只有 docker-desktop，无 go），
  所以那些断言是"编译过"而非"跑过"——这句必须写进 commit，
  否则后人会以为它被验过了。
- 平台判断要抽成纯函数才可测：`tray.Supported()` 与 `runtime.GOOS`
  都不可替身，所以把"该不该降级"抽成 `trayUnsupportedReason() string`,
  两端各写测试。
- 纯粹的跨平台 helper 别放进带 tag 的文件：`pluginTempDir` 是纯
  `os.MkdirTemp`，放在 windows-tagged 文件里会让 linux 侧也编不过。

相关：[[verify-the-object-still-exists]]、[[zero-coverage-packages-hide-real-bugs]]。

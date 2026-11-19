---
name: project-state-2026-11-10
description: 2026-11-10 收尾状态——三层验证全绿、linux 首次真跑、已知未做项仅剩 linux 插件
metadata:
  type: project
---

**2026-11-10 收尾（当日 101 个提交）**。下一次接手先看这里。

## 验证路径，现在都绿

| 路径 | 命令 | 覆盖 |
|---|---|---|
| Windows 单测 | `python tools/build/test.py` | 全部包 + 覆盖率 |
| Linux 编译 | `python tools/build/build.py cross` | 生产代码 + **含测试代码的静态检查** |
| Linux 真跑 | `python tools/verify/verify_linux.py` | 容器内 32 包全绿（`golang:1.27-alpine`，daocloud 源） |
| Linux 二进制 | `python tools/verify/verify_linux.py --binary` | 交叉编译产物真能跑 + `ldd` 证静态链接 |
| Windows 真机 | `python tools/verify/verify_all.py` | 6 项（tray/examples/handles/plugin/**failpath**/sinks） |
| 失败路径 | `python tools/verify/verify_failpath.py` | 唯一必然失败的场景（已并入 verify_all） |
| 跨方言回归 | `python tools/verify/regress_all.py` | 10 项，跑完自动追加 linux 真跑 |

**Why:** 这些路径都是当天一个个加的，而"散着的脚本没人记得跑"这个项目里
已经栽过五次（`stop_gui.py` 读一个没人写的文件、`SLAFailed()` 无调用方、
`--open` 有文档无读取、controller sink 有校验无装配、linux 测试缺 tag）。
所以每条都尽量接进一个入口 + 把理由打进输出。

**How to apply:** 改完代码至少跑 `test.py` + `build.py cross`；
涉及平台相关代码必须加 `verify_linux.py`；
大改之后跑 `verify_all.py` 与 `regress_all.py`。

## 当天修掉的（按严重度）

- **错误率能算出 200.00%**（`internal/metrics.ErrorRate`）：分子数"错误条目"
  而不是"失败迭代"，一次迭代多条错误就破 1。影响 6 处（SLA + 终端报表 +
  html/otlp/prometheus）。**根因是 examples/ 全是挑过的成功路径**，
  失败链从没被跑过——所以补了 `examples/yaml/scen-failpath.yaml` 与
  `verify_failpath.py`（判据：迭代照计、错误率恰 100%、传输与检查点分类分开、
  退出码 1）。负向验过：还原旧公式，它报"200.00% 超过 100%"。
- **C ABI 重连泄漏**：换新句柄不还旧的，每断一次线漏一条连接（`internal/agent`）
- **配额口径错**：连接复用率按 max 合并，分布报表上"有一半没复用"消失
- **Lua 嵌套表静默降级**：`api.send` 的自定义报文整段变成 `"table: 0x..."`
- **反向不对称**：`ctx:set` 存表、`ctx:get` 读回文本
- **TDM 取数诊断整条链通却没有生产方**（`internal/metrics.TDMStat`）：
  四个字段、Clone/MergeFrom、json tag、reporter 的 Snapshot、
  renderLive/renderFinal 渲染、MergeInto 合并**全接好了**，
  而 grep 全仓没有一行写它们。于是用户开了 TDM 想问"取数延迟多少、
  队列还剩多少"只能翻日志。已补 tdmRepo 计数 + 每轮刷 bucket。
  顺手修 `QueueDepth` 被累加的口径错（瞬时值，累加会只增不减）。
  **这是本次第六个"建了没接"，也是最深的**——消费方个个正常，
  所以读代码看不出问题。见 `whole-pipe-wired-except-the-tap.md`。
- **SLA → 退出码未接线**、**`len()` 字节切片坏 UTF-8**（三处）、
  **五个文档腐烂**、**四个"配了没反应"**、**两个平台断裂**、
  **两个我自己引入的 bug**（`Close()` 关不掉未 Serve 的监听 / `SUITES` 表少标一个 mock）

## 示例并发全部对过账（99 commits 前后补）

撞到 `scenario.yaml`(yaml) 超售后，把全部示例的 `users` 列出来对账：
2/4/8/50/50/50/50/100 都有，而真正被 `verify_examples.py` 覆盖的**只有低并发那 5 个**。
另查出 `lua/scenario.yaml` 同病（0.2%），已降；另三个说明为何不进例行检查
（browser 60 秒太慢 / tdm 打内网必然连不上 / go 要先 script build）。

判据不是"错误率是否 0"，而是**这个示例的第一职责是什么**：
示例要"照抄就能跑通"，展示压测能力交给验收记录与真机目标。

`verify_all` 现在给 examples 传 `--require-mock`——没这个 flag 时
那条会永远报"需人工确认"，而汇总结里只显示"失败(1)"，看不出原因。

## 唯一已知未做项：linux 插件

结论不变，但**从"说了不做"变成"说了不做且不许偷偷做"**：
`plugin_linux_test.go` 钉住 stub 必须返回非空错误，
负向验过（改成 `nil, nil` 立刻红）。理由见 `docs/19 §6.3`。

## 复盘：我判错约六次，每次都靠"写探针/跑对照"纠正

其中两次差点误报（SLA 接线"反了"其实是我场景选错；linux 工具"没抓到失败"
其实探针在死分支里）。教训都在 `.claude/memory/` 里，尤其
`build-failure-can-masquerade-as-test-pass.md` 那两条**连败**记录。

另有一次操作失误记在这里：改 `.claude/memory` 的脚本断言失败时把文件写空了，
而那个 commit 已经推上去。靠 `git checkout <上一个好 commit> -- <文件>` 还原。
**改文件的脚本要在写盘前校验内容非空**，否则一次失败的替换就能毁掉整份记忆。

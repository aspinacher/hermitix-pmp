---
name: silent-wrong-channel-not-error
description: 配置项对不上时引擎会静默走另一条路——TDM 示例"名字对不上→用本地.dat"，报表全绿但一天没连过 TDM
metadata:
  type: feedback
---

**最险的 bug 不是崩掉，是"配了 B 实际走 A，而两边都不报错"。**
配置项之间的对应关系如果靠"名字匹配"或"隐式约定"维系，
一旦对不上，引擎往往有一条能跑通的退路——于是它不报错，
报表全绿，你以为成功了。

**Why:** 2026-11-10 查出 `examples/lua/scenario-tdm.yaml`：它声明数据集
`tdm.orderDataSet`，而脚本读 `ctx:param("orderId")`。名字对不上，
于是每次都从本地 `.dat` 取数——**TDM 一天都没连过，而 TPS/错误率/事务
全部正常**。要发现只能问"到底有没有发出 TDM 请求"。

根因：通道由**名字前缀**决定（`internal/params` 的 `CutPrefix`，
带 `tdm.` 才走 TDM），**不是**由场景里 `source: tdm` 决定。
所以"换场景换数据源靠改一个字符串"做不到——那个字符串本身就是通道选择。

**How to apply:**
- 判"这条链路真的通了吗"，看**对端有没有收到东西**，不看本地指标。
  本例判据是 100% 错误率 + `dial tcp: lookup tdm.internal: no such host`;
  改之前那 0.5% 正是"静默用了旧文件"。
- **用探针钉死分支**，别靠读代码推断。当时我在两个代码路径间来回改错两次，
  最后是一个 10 行测试定的案：不带前缀读 → 走本地；
  带前缀读 → 真去 Post。**争论分支语义时写测试，不要写注释。**
- 拿不准就先 `git checkout --` 全部还原，再用最小改动重做。
  我中途把三个文件改成了错的方向（场景、脚本都想改），
  还原后一次只动"新建一个专用脚本"这一处。
- 跨文件共用的脚本（一个 `.lua` 三个场景用）改名前先
  `grep -rn "<file>" examples/` 数一数有几处引用。
- 顺带：`ctx:param` 取不到数返回 `nil` 而不抛错，**必须查第二个返回值**。
  不查就会把 `nil` 拼进 URL（`?id=nil`），服务端当正常请求收下，
  压测数据全脏还看不出问题。

相关：[[verify-behavior-not-return-values]]（本例是它的极端形态：
不是返回值撒谎，是整条链走了别的路）、
[[audit-docs-against-actual-behavior]]。

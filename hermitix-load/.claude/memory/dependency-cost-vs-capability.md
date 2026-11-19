---
name: dependency-cost-vs-capability
description: 评估第三方库时分两层看——技术能力满足约束 vs 契合项目既定目标；go-plugin 的实例
metadata:
  type: feedback
---

引入一个库之前，除了问"它能做到吗"，必须再问"它的代价与本项目既定目标冲不冲突"。
技术更优 ≠ 本项目更合适。

**Why:** 评估 hashicorp/go-plugin 时的实例。它三条硬约束**全 PASS**
（`CGO_ENABLED=0` 下编译运行成功、依赖里 0 个 cgo 包、跨进程能传 Go
接口），按纯技术标准是该选它。但它把依赖从 22 个 module 推到 43 个、
模块缓存从 12 条目涨到 1GB——这与用户早先明确的"绿色版/无网一键安装"
正相反。而且它买来的能力（跨进程传 Go 对象）只有 HTTP-based 插件用得到，
TCP/WS/自定义帧压根没有可共享的连接池。为少数场景把整个项目的依赖面
翻倍，账算不过来，故弃用。

**How to apply:**
- 先列项目**已经确定的目标**（本例是 `CGO_ENABLED=0` 单文件 + 绿色交付），
  再拿新库的代价去撞，而不是只看它新提供的能力
- 代价要实测，不能估：`go list -m all` 数 module、`du -sh` 量缓存
- 顺带一条教训：我想"go-plugin 只走 net/rpc 省掉 grpc"，
  实测**省不掉**——库自身 import 了 internal/grpcmux，跟调用方走哪条路
  无关。**"用它的子集"往往不成立**，因为依赖是库的而不是你的。
- 结论反复了三次（C ABI → go-plugin → 回到 C ABI）。反复过程本身
  留档有价值：它证明"技术上更优"与"本项目更合适"是两回事。

相关：[[doc-examples-need-tests]]

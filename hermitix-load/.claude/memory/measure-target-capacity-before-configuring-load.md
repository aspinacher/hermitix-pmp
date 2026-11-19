---
name: measure-target-capacity-before-configuring-load
description: 压测示例的并发数要用目标实测的吞吐定，不是拍脑袋——mock 峰值在并发 4，超过就崩
metadata:
  type: feedback
---

给压测场景配并发之前，**先量目标能扛多少**。数字不是拍脑袋来的，
而是从目标实测的吞吐曲线里取的。

**Why:** 2026-11-10 整目录时发现四个示例稳定报 transport_error。
实测 `tools/mock/mockserver.py`（Python 的 `BaseHTTPRequestHandler`，
thread-per-connection）的吞吐曲线：

| 并发 | 吞吐 |
|---|---|
| 1 | 423 req/s |
| **4** | **1150 req/s（峰值）** |
| 16 | 117 req/s（崩了，比 1 并发还低） |

所以**用户数必须 ≤ 4**。原先示例配 8 或 50，稳定报连接错误。
用户分不出"示例烂"和"目标被压垮"——这与本项目反复查到的
"配了没反应"是同一族。

**How to apply:**
- 量目标的吞吐要**扫并发**（1/4/16…），不是只测单并发：
  thread-per-connection 这类模型在并发升高时吞吐**会掉头**，
  只测一个点会得出完全相反的结论。
- 场景里的 `users` 与 `pool.workers` 要一起改：引擎有条校验
  "组装线程多于用户槽位会导致部分线程空转"，`compose(8) > users(4)` 直接被拒。
- 场景文件里的并发数要写清**为什么是这个数**（把实测曲线写进注释），
  否则下一个人会以为它随便定的、随手调大。
- 判据：示例的第一职责是"照抄就能跑通"，不是"展示压测能力"。
  后者交给验收记录与真机目标。

相关：[[flaky-test-means-target-saturated]]（同一主题的另两次：
一次是我归因错成"未预热"，一次是工具自己没预热）。

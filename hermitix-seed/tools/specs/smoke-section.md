## 冒烟：一次跑完所有 CLI 命令

```bash
tools/bin/hx-smoke.exe            # 跑全部顶级命令 + serve 起停探测（-v 透传子进程输出）
```

一条命令验完整套 CLI：demo → run → preview → check → verify → replay →
infer → diff → param get/set → plugin list → node list → serve。
任一失败退出码 1；`-v` 可看到具体哪一步的输出。

两道内建防呆：

- **jar 陈旧先打包**——先跑 `hx-stamp`，过期就重新 package；冒烟拒绝验旧代码（坑 9）
- **步骤惰性求值**——verify/replay 的批次目录、infer/diff 的样例文件都是前几步的
  真实产物（构造步骤表时它们还不存在，所以用闭包延迟取）

实测输出形如 `[通过] run (退出码 0)` … `冒烟结果：通过 13，失败 0`。
2026-11-13 首跑即抓到两处真实问题：`param get` 多传了参数名（语法是
「脚本 实体 字段」）、`diff` 的形态比对只对**定长**输出实现——随后 demo 脚本
补了定长输出（展示多输出端：CSV + XML + 定长）。
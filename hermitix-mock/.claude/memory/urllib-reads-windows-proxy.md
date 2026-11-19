---
name: urllib-reads-windows-proxy
description: Windows 上 Python urllib 会读注册表的 IE 代理，测试工具打 127.0.0.1 必须显式绕过，否则「服务明明起来了却连不上」极难排查
metadata:
  node_type: memory
  type: feedback
---

2026-11-10 实测：`urllib.request.getproxies()` 在这台 Windows 上返回
`{'http': 'http://10.110.110.9:8118', ...}`——**环境变量里并没有 `http_proxy`**，
那个值来自 **Windows 注册表的 IE 代理设置**（Python 3.14 会读）。

后果：e2e_smoke 打 `http://127.0.0.1:11000` 时请求被送去公司代理 → 拿到
`ConnectionRefusedError`，**而同一时刻 raw-socket 直连 127.0.0.1 成功**、
`localhost` 也成功（在代理豁免名单里）。于是症状是「服务 bind 成功了、日志完整、
netstat 双栈在听、进程活着，但 Python 侧就是连不上」——极像产品缺陷，实际是客户端配置。

**Why:** 我为此连翻三个错误方向、各花十几分钟：先怀疑 netty 版本仲裁老坑
（CLAUDE.md 明载的「静默丢事件」），再怀疑 IPv6 优先，最后才逼到代理。
前两个都被快速证伪（bind 日志在 / getaddrinfo 只返 AF_INET），
**但证伪的过程本身很贵**——根因在一个我从没想过的层（客户端代理）。

**How to apply:** 任何 Python 测试/探测工具要打本机回环地址，**用本仓库现成的
`tools.utils.net.open_local`**（它内部就是禁代理的 opener）：

```python
from tools.utils.net import open_local      # 替代 urllib.request.urlopen
with open_local("http://127.0.0.1:11000/api/ping", timeout=5) as r:
    ...
```

**别再自己 `build_opener(ProxyHandler({}))`**——2026-11-10 我正是这么干的，
后来才发现 `tools/utils/net.py` 早就存在、docstring 写明了同一个坑，
于是又得回退手写实现、把 6 个漏掉的工具接上它。**动手写工具函数前先 grep
`tools/utils/` 有没有现成实现。**

判据（下次遇到「服务起来了但连不上」）：**同刻对比 raw-socket 与 urllib**——
若 raw-socket 通而 urllib 拒，九成是代理；再看 `urllib.request.getproxies()`。

同类纪律的延伸：**排障时先分层验证**（socket 层 / HTTP 客户端层 / 服务层），
不要一上来改最可疑的那层（netty）。

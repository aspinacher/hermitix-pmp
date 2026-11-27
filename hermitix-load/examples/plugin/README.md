# echo 插件示例

hermitix-load 协议插件的最小可运行样例。功能是"把请求原样回显"，
毫无业务价值——**它的价值在于把"实现一个协议插件需要做什么"完整演示一遍**，
而且能跑。照它改比读文档快。

```
examples/plugin/
  echo/echo.c        插件源码（纯 C，约 70 行）
  scenario.yaml      引用它的场景
  README.md          本文
```

## 快速开始

```bash
# 0. 一键验证（编译 + 就位 + 跑 + 断言，推荐先跑这个）
go run ./tools/verify/verify_plugin_example

# 或者手动：
# 1. 编译插件（任何能出 DLL 的 C 编译器都行）
gcc -shared -o echo.dll echo/echo.c

# 2. 放到 hermitix.exe 同级的 plugins/ 目录
mkdir -p bin/plugins
cp echo.dll bin/plugins/

# 3. 跑场景
bin/hermitix.exe run examples/plugin/scenario.yaml
```

启动日志里应出现：

```
[信息] 插件: 已加载 1 个协议插件: [echo]
```

结束时应是 `总错误率 0.00%`。

**"通了"的判据不是日志里有插件名**——那只能证明文件被扫到了。
真正的判据是错误率为 0：`plugin-demo.lua` 里有
`api.check("驱动返回 200", res.status == 200)`，
只有插件 `do()` 真的被调用且返回 200，它才过得去。
把 DLL 撤掉再跑同一场景会变成 **100% 错误 / check_failed 4 次**，
两者一比，"链路真的通了"才算有证据。

**gcc 这一步没有你就编译不了**：本机若无 gcc，先装一个
（`winget install BrechtSanders.WinLibs.POSIX.UCRT --source winget
--accept-package-agreements --accept-source-agreements --disable-interactivity`）。
portable 包装完**不进 PATH**，验证脚本会自动去
`WinGet\Packages` 下翻，手动编译则要自己指路径。

## 契约：六个函数

宿主靠 `GetProcAddress` 按名找函数，**名字必须逐字一致**。
拼错一个字母的表现是"插件没被加载"，且没有任何错误提示——
这是最难查的一类失败，所以宁可抄也不要手打。

| 函数 | 作用 |
|---|---|
| `hermitix_driver_abi_version` | 返回 ABI 版本（当前 1）。不匹配会被拒绝并说明原因 |
| `hermitix_driver_name` | 返回驱动名，即场景里 `protocol.driver` 要填的值 |
| `hermitix_driver_open` | 建立会话，返回一个**不透明句柄**（非空即成功） |
| `hermitix_driver_do` | 执行一次交互，返回 malloc 分配的字符串 |
| `hermitix_driver_close` | 关闭会话，须可重复调用 |
| `hermitix_driver_free` | **释放插件自己分配的内存** |

### 三条最容易踩的契约

**1. 返回的字符串必须 malloc，且必须导出 free。**

宿主用 `hermitix_driver_free` 归还插件返回的内存。如果你用本进程
（宿主）的 `free`，或干脆不导出 `hermitix_driver_free`，结果是
**堆损坏**——可能在几分钟后的一个不相关地方才崩，几乎无法定位。

**2. 句柄对宿主是不透明的。**

宿主只是把它原样传回给 `do`/`close`。别指望它是某个特定值，
也别在 `do` 里假设它经过某种校验。

**3. 会话配置是 JSON 字符串，不是结构体。**

`open` 收到的是宿主序列化后的 JSON（`endpoint`/`headers`/`options`）。
`do` 收到的也是 JSON。用你喜欢的任何方式解析（cJSON、手写都行）。

## 场景里怎么引用

```yaml
script:
  type: lua
  path: scripts/xx.lua
protocol:
  driver: echo            # ← 插件报上来的名字
  options:
    endpoint: "whatever"  # ← 原样进 open 的 JSON
```

脚本写法与 HTTP 驱动完全一致（`api.http(step, {...})`）——
**换协议不改脚本**，这是驱动层的意义。

## 数据流

```
Lua api.http(step, req)
  → scriptrt.API.Http
    → proto.Session.Do          （插件驱动 = C ABI 调用）
      → hermitix_driver_do      ← JSON in
        ← JSON out（malloc）
      → readAndFree              ← 调插件的 free 归还
    → Result（status/body/errKind/duration）
  → 报表
```

## 现在还不支持的

| 项 | 状态 |
|---|---|
| Linux 插件 | 暂不支持。宿主只实现 Windows 的 LoadLibrary 路径；
Linux 上 `LoadPlugins` 会给明确错误而不是崩 |
| 会话断后重连 | 已支持。`do` 返回空或句柄失效时，宿主会重新 `open`
再重试一次。但这依赖你的 `open` 能重入——如果 open 失败第二次
会留下空句柄，后续调用都报 transport_error |
| 插件调用引擎能力（连接池等） | 不支持。C ABI 传不了 Go 对象。
HTTP-based 的驱动请继续用内置静态注册（原 `docs/19` §3.5，已归档；
现行 canonical＝jar 插件，见第一档归档 `../../../_doc-archive-2026-11-25/hermitix-load-docs/协议插件/`） |

## 用 Go 写插件

可以，但要 cgo，代价明确：

- 产物从 ~45KB 变成几百 KB，且依赖 MinGW 运行库
- 需要 gcc（与编 C 版同一个前提）

骨架：

```go
package main

/*
#include <stdlib.h>
int hermitix_driver_abi_version(void) { return 1; }
const char* hermitix_driver_name(void) { return "mydriver"; }
// ... 其余四个函数同理，CGO 会把它们导出
*/
import "C"

func main() {}
```

**建议先用 C 版跑通链路**，确认契约理解对了再迁 Go。直接上 Go 会把
"契约写错"和"cgo 用法错"混在一起，很难分辨。

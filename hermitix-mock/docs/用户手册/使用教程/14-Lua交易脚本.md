# 14 · Lua 交易脚本

> **场景**：交易逻辑用 **Lua** 写（`scriptType: lua`）——Groovy 与 Lua 同进程并存，
> 存量 Groovy 交易零改动。适合已有 Lua 技能栈的团队/平台。

## ① 适用

- 新交易用 Lua，存量 Groovy 交易照跑（同组混跑都行）；
- Lua 侧无 `request/response` 参数——能力经 **`api:*` 全局函数**取用。

## ② 前置

```bash
hutil build package
hutil run httpServer
```

仓库自带现成样例 `scripts/httpServer/lua-demo.zip`：Lua 交易（`/api/lua/echo`）与
Groovy 交易（`/api/legacy/echo`）**同组混跑**——已在仓，投放在位即可直接联调。

## ③ 步骤

### 1. 写 Lua 交易组

```
luademo/
└── echo/
    ├── transaction.yaml
    └── main.lua
```

`transaction.yaml`：

```yaml
method: GET
path: /api/lua/echo
scriptType: lua            # groovy | lua；缺省 groovy（向后兼容）
main: main.lua             # 注意：.lua 后缀
entry: execute             # Lua 函数名 function execute() ... end
```

`main.lua`：

```lua
function execute()
  local acct = api:hquery("acct")        -- 查询参数（首值；无则 nil）
  local body = api:hbody()               -- 请求体文本
  local pathId = api:hpath("id")         -- HTTP 模板路径参数
  local ctype = api:hheader("Content-Type")
  api:hstatus(200)
  api:hout("X-Trace", "lua-demo")
  api:htext("OK:" .. (acct or "-") .. "|len=" .. string.len(body or ""))
  -- JSON 响应：api:hjson(json.encode(out))（json.encode 已内置）
end
```

**Lua API 全表**（`api:xxx(...)` 冒号调用）：

| 函数 | 说明 |
|---|---|
| `hquery(name)` / `hheader(name)` | 取查询参数/请求头首值；无则 `nil` |
| `hbody()` / `hpath(name)` | 请求体文本 / 模板路径参数 |
| `htext(t)` / `hjson(jsonText)` | 文本 / JSON 响应（JSON 经 `json.encode(table)`） |
| `hstatus(code)` / `hout(k, v)` | 状态码 / 响应头（HTTP 语义） |

### 2. 打包投放并调用

打包命令同 01 篇（zip 根 = `luademo/`），投 `scripts/httpServer/`。

```bash
curl "http://127.0.0.1:11000/api/lua/echo?acct=6222"
```

## ④ 验证

- 响应头带 `X-Trace: lua-demo`，体为 `OK:6222|len=0`；
- 同组混跑：`/api/legacy/echo`（组内 Groovy 交易）与 Lua 交易各自正常（双 200）——
  `scriptType` 是**交易级**键，按交易分派，引擎无感；
- 仓库自带 lua-demo.zip：`{"count":3,"acct":"6222","count2":6}` 形态的 JSON 响应
  （该样例演示 `json.encode` 与数值处理）。

## ⑤ 排障（按命中频率）

| 现象 | 最可能原因 | 处置 |
|---|---|---|
| 「未定义入口函数 execute」 | yaml 的 `entry` 与 Lua 函数名不一致 | 核对 `entry: execute` 与 `function execute()` 拼写 |
| 语法错误被 strict 拒载 | Lua 侧静态校验 = luaj 编译试运行（语法错即拒） | 按日志指出的 chunk 名与错误修；死循环静态拦不住（运行期超时兜底） |
| `api:htext` 传了 nil | Lua 字符串拼接遇 nil 报错 | 用 `(acct or "-")` 兜底（样例写法） |
| 想要 JSON 响应 | 用 `api:hjson(json.encode(t))` | `json.encode` 已内置；注意它输出的是**字符串** |
| 想调 Java 工具库 | Lua 侧走 `tools:xxx(...)`（脚本工具库扁平函数） | 见《平台公共/13-脚本工具库》与样例库 §15 |

## ⑥ 深入

- 双语言分派机制：[02-运行时骨架与脚本引擎](../../开发手册/设计方案/平台公共/02-运行时骨架与脚本引擎.md)
- 完整样例：[样例库 §13](../样例库.md)
- 脚本工具库（参数化/国密/缓存）：[样例库 §15](../样例库.md)
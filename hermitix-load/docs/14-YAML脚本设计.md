# YAML 声明式脚本设计

> 状态：v1.0（2026-11-09）
> 定位：**第三种脚本形态**——在 LoadRunner 式 Lua/Go 之外，提供 YAML
> 声明式步骤编排。三者共存，不是替换。

---

## 1. 为什么要第三种形态

当前两种方言覆盖了"写代码"的场景，但漏掉了压测团队里很大一群人：
**测试工程师**。他们的痛点是：

- 会写接口用例，但不想学 Lua/Go；
- 要的是"先发 A，从 A 的响应取 token，再带着 token 发 B"——
  这套流程用代码写很啰嗦，而"提取器 + 后置处理器"那类配置化工具
  正是为它设计的；
- 需要多人协作改同一份脚本，YAML 的 diff 比 Lua 清楚。

同时，YAML 脚本能**复用引擎已有的全部能力**（事务、检查点、参数化、关联、
driver 分发、sink、SLA），只是把"怎么编排"交给声明式。

## 2. 设计原则

0. **按自己的形态命名，不借别的工具贴标签**：方言名叫 `yaml`，取自它自己的
   载体格式。借一个流行工具的名字会让读者以为能迁移那边的脚本——
   本实现 任何同类工具的脚本格式都不兼容，承诺一件做不到的事不如不承诺。
   命名只描述"这是什么"，不描述"它像谁"。
1. **Apif 复用，不另起炉灶**：脚本只负责描述步骤，执行完全走
   `pkg/scriptrun` + `pkg/scriptrt` 那条链。这样三种方言的指标、
   错误分类、事务语义**完全一致**，不会出现"Lua 的 TPS 和 YAML 脚本的 TPS
   不是一个口径"。
2. **声明式但有分支能力**：不支持完整编程，但提供 `if` / `foreach` /
   `while`（带最大轮数）三个结构——覆盖"token 为空则重登录"这类常见需求。
3. **聚合而不嵌套**：步骤是**扁平数组**，用 `group` 字段分组（可视化时缩进），
   不用 YAML 嵌套。理由：嵌套结构 diff 不可读、IDE 折叠困难、容易写出
   深不见底的树。

## 3. 脚本格式

方案：**YAML 步骤编排**，不用 XML 配置树。

| 维度 | XML 配置树 | hermitix-load YAML |
|---|---|---|
| 心智负担 | 高（多半由 GUI 生成，手写痛苦） | 低 |
| diff 可读性 | 差（标签嵌套 + 属性堆叠） | 好 |
| IDE 支持 | 一般 | 好 |
| 表达力 | 强（但 90% 场景用不到） | 够用 |

### 3.1 完整示例

```yaml
name: 登录后查询订单（YAML 声明式）

vars:                          # 脚本级变量，支持默认值
  base: "http://127.0.0.1:18080"

steps:
  # —— 请求步骤 ——
  - name: GET /health
    group: 准备
    request: { method: GET, url: "${base}/health" }
    checks:
      - { name: 状态码200, expr: "${STATUS} == 200" }
      - { name: 无错误, expr: "${ERR} == ok" }

  - name: POST /login
    group: 认证
    request:
      method: POST
      url: "${base}/login"
      headers: { "Content-Type": "application/json" }
      body: '{"user":"${USER}","pwd":"${PWD}"}'
    thinkMs: 100
    transaction: 登录            # 事务名 = 步骤名时省略
    checks:
      - { name: 登录成功, expr: "${STATUS} == 200" }
    extract:
      - { name: token, left: '"token":"', right: '"', into: TOKEN }

  - name: GET /order
    group: 业务
    request: { method: GET, url: "${base}/order?id=${ORDER_ID}" }
    headers: { "X-Token": "${TOKEN}" }
    transaction: 查询订单
    thinkMs: 200
    checks:
      - { name: 有orderId, expr: "${BODY} contains orderId" }

  # —— 断言步骤 ——
  - name: 状态码必须为200
    assert: "${STATUS} == 200"

  # —— 分支 ——
  # if/for/while 都是映射而不是标量：条件写在 expr / var+in 里。
  # 写成 - if: '${STATUS} != 200' 会报 cannot unmarshal !!str into
  # yamlscript.IfNode。
  - if:
      expr: '${STATUS} != 200'
      then:
        - name: 重新登录
          request: { method: POST, url: "${base}/login" }
      else:
        - name: 跳过
          log: "状态正常，无需重登"

  # —— 循环 ——
  # in 只接受变量引用（${VAR}），不能内联字面列表。
  # for/while 的 steps 必须嵌在映射里（比 var/in/expr 深一层）：
  # 写成它的同级不会解析错，但循环体一次都不执行——静默。
  - for:
      var: ITEM
      in: '${ORDER_LIST}'
      maxTimes: 100
      steps:
        - name: 批量查询
          request: { method: GET, url: "${base}/order?id=${ITEM}" }

  - while:
      expr: '${STATUS} != 200'
      maxTimes: 3
      steps:
        - name: 重试
          request: { method: GET, url: "${base}/health" }

  # —— 纯日志 / 停顿 ——
  - log: "迭代 ${ITER} 完成，TOKEN=${TOKEN}"
  - thinkMs: 500

  # —— 事务单独打点 ——
  - transaction: 结算
  - request: { method: POST, url: "${base}/settle" }
  - transactionEnd: 结算
```

### 3.2 预置变量（每个步骤后自动更新）

| 变量 | 含义 |   LoadRunner 的对应 |
|---|---|---|
| `STATUS` | 上一步的状态码 | — |
| `ERR` | 上一步的错误分类 | — |
| `BODY` | 上一步的响应体 | — |
| `HEADER.<name>` | 上一步的响应头 | — |
| `DURATION_MS` | 上一步耗时 | — |
| `USER_ID` | 虚拟用户编号 | `ctx:id()` |
| `ITER` | 当前迭代序号 | `ctx:iteration()` |
| 派生变量 | `extract` 定义的，如 `TOKEN` | LoadRunner 的关联值 |

**`${VAR}` 替换发生在请求发送前**，替换范围含 url/headers/body/assert 表达式。

## 4. 执行模型

```
ScenarioFile
   └─ 解析为 []Node（扁平树，含子节点 for if while then else）
        └─ VuserRuntime
             ├─ 维护 vars map（预置 + 派生）
             ├─ 逐个执行 Node：
             │    request  → buildAndSend → 更新预置变量
             │    checks   → 逐条求值
             │    extract  → 匹配 → 写 vars
             │    if/for/while → 递归执行子 steps
             │    log/think → 直通
             └─ 每个 request 步骤天然是一个 Lua 的 api.http()
```

**关键**：每个 `request` 步骤最终就是一次 `api.Http(step, req)`，
所以事务、netMs、错误分类  Lua 方言**零差异**。

## 5. 表达式引擎

`checks`   `if`/`while` 的表达式用**受限表达式**，不用完整 Lua/Go：

```
${STATUS} == 200
${STATUS} >= 200 and ${STATUS} < 300
${BODY} contains login
${TOKEN} != ""
${DURATION_MS} < 500
```

实现：把 `${VAR}` 还原成值后，用 Go 手写一个极简求值器（约 200 行）
支持 `== != < <= > >=`、`contains`、`and/or/not`、字符串/数字/布尔字面量。

**不引入 expr-lang 之类的库**：需要的能力只有这几种，自写保证行为可预测
（错误信息可控、无隐式类型转换的坑）。

## 6.  现有 ScriptFuncs 的整合

`scriptrun.ScriptFuncs` 已支持方言注入。YAML 脚本是第三个实现：

```go
// internal/yamlscript 把 YAML 脚本编译成 ScriptFuncs
func LoadSteps(path string) (ScriptFuncs, error)

// Action = 迭代执行所有顶层步骤
// Init   = 若脚本声明了 init 段则执行
// End    = 若脚本声明了 end 段则执行
```

YAML 里也可写 `init:` / `end:` 段（可选），语义  Lua 同名段一致。

## 7. 分期

| 阶段 | 内容 | 验收 |
|---|---|---|
| J1 | YAML → Node 解析 + 变量替换 + request/think/log 步骤 | 一个只读接口场景跑通，netMs 有值 |
| J2 | checks + extract（关联） | token 提取后带入第二个请求，e2e 验证 |
| J3 | if / for / while + 表达式求值器 | 分支 循环场景跑通 |
| J4 | init/end 段 + 事务单独打点 + Go 方言 CLI 同款对齐 |   Lua 版指标一致（用 go run ./tools/lib/compare 比对） |

> 落地状态：J1/J2/J3 已完成（2026-11-09，commit f886bca），
> 表达式支持 `== != < <= > >= contains`   `and/or/not`、圆括号分组。
> 剩余 J4。

## 8. 需要确认的点

| 项 | 当前决策 | 备选 |
|---|---|---|
| 脚本格式 | YAML | XML 配置树（兼容存量） |
| 表达式 | 自写受限求值器 | 内嵌 Lua |
| 循环上界 | `maxTimes` 显式必填 | 默认 1000 |
| 是否支持 CSV 数据文件 | 复用现有 params 机制 | 独立机制 |
| 可视化编辑 | 做，分期推进，见 docs/15 | 不做（CLI 为主） |

## 9. 我的建议

先做 J1+J2——那两步就能覆盖"登录拿 token → 带 token 调业务"这个
最高频的压测场景，且能复用已验证的提取器（correlation 的 `left=>right`）。
J3 的分支循环在没有真实需求前容易过度设计。

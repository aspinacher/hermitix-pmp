# 01 · HTTP 接口联调

> **场景**：下游的 HTTP/JSON 接口不可用（没环境/没数据/限流），你要把它挡掉，让被测系统
> 的调用路径照常跑通。这是最高频场景——90% 的联调从这里开始。

## ① 适用

- 被测系统通过 HTTP 调下游（REST/JSON 最常见）；
- 你需要**可控响应**（按入参回不同结果、回错误码、回延迟）；
- 不需要起 Web 容器时别用 WAR——HTTP 模式就是轻挡板。

## ② 前置

```bash
hutil build package                    # 一次性：打 fat jar
hutil run httpServer                   # 起挡板（--mode=httpServer）
# 就绪判据：日志含「热加载已启动」+「监控端点已启动 ... :19999/metrics」
```

- 业务端口 **11000**（`hermitix.httpServer.port`）；监控 **19999**；
- 交易组目录 `scripts/httpServer/`（投放 zip 即生效）。

## ③ 步骤

### 1. 写第一个交易组

```
mygroup/
└── pay/
    ├── transaction.yaml     # 路由与入口
    └── main.groovy          # 交易逻辑
```

`transaction.yaml`：

```yaml
method: GET
path: /api/pay/query
main: main.groovy
entry: execute
```

`main.groovy`：

```groovy
void execute(request, response) {
    response.json([code: 0, msg: "查询成功", acct: request.getQueryParam("acct")])
}
```

### 2. 打包投放（zip 根 = `pay/`，别多包一层组名）

```bash
python -c "import zipfile, os
with zipfile.ZipFile('mygroup.zip', 'w') as z:
    for root, _, files in os.walk('mygroup'):
        for f in files:
            p = os.path.join(root, f)
            z.write(p, os.path.relpath(p, 'mygroup'))"
mv mygroup.zip scripts/httpServer/
```

### 3. 等热加载（≤1 个扫描周期，默认 5s，无需重启）

```bash
# 判据：日志出现「处理组 zip: mygroup.zip」
```

## ④ 验证

```bash
curl "http://127.0.0.1:11000/api/pay/query?acct=622200001"
# 期望：{"code":0,"msg":"查询成功","acct":"622200001"}
```

**按入参分流**（同一交易回不同结果）——改 `main.groovy` 再打包投放即可：

```groovy
void execute(request, response) {
    def acct = request.getQueryParam("acct")
    if (acct == null || acct.isBlank()) {
        response.status(400); response.json([code: 1, msg: "acct 必填"])
        return
    }
    if (acct.startsWith("6222")) {
        response.json([code: 0, acct: acct, name: "联调户"])
    } else {
        response.status(404); response.json([code: 1, msg: "户不存在"])
    }
}
```

**回错误码/延迟**不改脚本——交易级声明式（见[样例库 §1](../样例库.md)）。

## ⑤ 排障（按命中频率）

| 现象 | 最可能原因 | 处置 |
|---|---|---
| 404 且日志无「处理组」 | zip 里多包了一层组名 | 重打：zip 根直接是 `pay/` |
| 404 但日志有「处理组」 | 路由不匹配（method/path 拼写） | 核对 `transaction.yaml` 与 curl 路径 |
| 交易没上线、日志有校验拒绝 | 脚本违反 strict 校验（红线见快速开始 §4） | 按日志指出的行修脚本 |

## ⑥ 深入

- 响应全能力（json/text/status/header/SSE）：[01-HTTP挡板](../../开发手册/设计方案/挡板运行时/01-HTTP挡板.md)
- 声明式免脚本：[05-声明式交易](../../开发手册/设计方案/平台公共/05-声明式交易（方案草案）.md)
- 故障注入（503/断连）：[样例库 §8](../样例库.md)
- 全部 API：[脚本 API 速查](../脚本API速查.md)
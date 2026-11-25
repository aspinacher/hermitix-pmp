# 02 · TCP 报文联调

> **场景**：下游是裸 TCP 接口——固定头/长度前缀的自定义报文，或银行 SWIFT MT。
> HTTP 挡板覆盖不到协议层，用 TCP 模式。

## ① 适用

- 报文是二进制/定长/带长度前缀，或 SWIFT MT（`{1:}{2:}{4:}` 块结构）；
- 需要**按报文内容路由**（cmdId / routeKey）；
- ISO 8583 / Modbus 也走 TCP 模式（codec 不同，方法相同）。

## ② 前置

```bash
hutil build package                    # 一次性
hutil run tcpServer                     # TCP 端口**由交易组决定**（transaction.yaml 的 port）
# 就绪判据：日志含「热加载已启动」
```

- 交易组目录 `scripts/tcpServer/`；TCP 无固定端口——**一组一实例**（同组多进程会抢端口）；
- codec 八种（**kebab-case 小写**）：`fixed-header` / `length-prefixed` / `delimiter` /
  `iso8583-raw` / `iso8583` / `iso20022` / `swift-mt` / `modbus-tcp`。

## ③ 步骤（SWIFT MT 例，最典型）

### 1. 写交易组

```
swiftmt/
└── mt103/
    ├── transaction.yaml
    └── main.groovy
```

`transaction.yaml`：

```yaml
port: 10013                    # 避开自带样例组占用的 10001~10007
cmdId: 103                     # swift-mt 的 msgType 即路由源（I103→103）
codec:
  type: swift-mt
  config:
    lengthFieldLength: 4       # 长度前缀 2/4
    validate: true             # 入站字段级校验（MT103/202/940/950/101/300 核心集）
main: main.groovy
entry: execute
```

`main.groovy`（headers 即契约）：

```groovy
void execute(request, response) {
    response.setHeader("msgType", "103")
    response.setHeader("direction", "O")
    response.setHeader("fieldOrder", request.getHeader("fieldOrder"))   // 保序重建
    response.setHeader("field20", "ACK" + request.getHeader("field20"))
}
```

### 2. 打包投放

```bash
python -c "import zipfile, os
with zipfile.ZipFile('swiftmt.zip', 'w') as z:
    for root, _, files in os.walk('swiftmt'):
        for f in files:
            p = os.path.join(root, f)
            z.write(p, os.path.relpath(p, 'swiftmt'))"
mv swiftmt.zip scripts/tcpServer/
```

### 3. 等热加载（≤5s）后联调

被测系统/联调工具连 `127.0.0.1:10013`，发一帧 MT103（**报文前加 4 字节长度前缀**——`lengthFieldLength: 4`，前 4 字节为报文字节数、大端）：

```
{1:F01BANKBEBBXXXX0000000000}{2:I103BANKCNBJ2U3003}{4:
:20:REF20261117-001
:20:REF20261117-001
:23B:CRED
:50K:/6222020000000000
:59:/6222021111000000000
:71A:SHA
-}
```

## ④ 验证

期望回一帧 MT103（实测样例）：

```
{1:F01UNKNXXXX0000000000}{2:O103UNKNXXXX0000N}{4:
:20:ACKREF20261117-001
}
```

- `field20=ACKREF20261117-001`（脚本写的 ACK 前缀）；`{2:O103...}` = 应答方向（direction=O）；
- `{1:}/{2:}` 里的 `UNKNXXXX...` 是编码器的缺省合成地址——要回真实地址，脚本里补
  `setHeader("basicHeader", request.getHeader("basicHeader"))` 与 `appHeader`（O 方向 + 对端地址）即可。

**换定长 codec**：把 `codec.type` 改 `fixed-header`、`cmdId` 改用路由键（如 `routeKey`），
脚本里 `request.getBytes()` 拿原始字节——其余步骤完全相同。

## ⑤ 排障

| 现象 | 原因 | 处置 |
|---|---|---
| 端口没监听 | `port` 与别组/进程冲突（**仓库自带样例组占 10001~10007**；冲突时日志 WARN「端口 … 被多个交易组声明」且组名序小者获胜），或组没上线 | 看日志端口绑定行与该 WARN；换 1001x 以上端口 |
| 回「长度非法/needMore」| 客户端发的长度前缀与报文不符 | 核 codec 的 lengthFieldLength 与客户端实现 |
| 「块结构非法」| SWIFT 报文括号/块号不完整 | 用 §③ 的报文原文对照 |
| 「块结构非法」| SWIFT 报文括号/块号不完整 | 用 §③ 的报文原文对照 |
| **连接被直接断开且日志无任何行** | `validate: true` 入站校验拒绝（MT103 必备 20/**23B**/32A/50a/59a/71A）——校验失败当前**不回写、不记日志**，直接关连接 | 对照必备字段补齐（本教程报文已含 `:23B:`）；排查期可临时 `validate: off` |
## ⑥ 深入

- codec 全形态与细节：[02-TCP挡板](../../开发手册/设计方案/挡板运行时/02-TCP挡板.md)（SWIFT §3.3 / Modbus §3.x）
- 更多报文样例：[样例库 §5 SWIFT / §11 Modbus](../样例库.md)
- 故障注入（disconnect/garbage/partial）：[样例库 §8](../样例库.md)
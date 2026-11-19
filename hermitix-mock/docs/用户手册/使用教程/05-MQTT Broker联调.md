# 05 · MQTT Broker 联调

> **场景**：IoT/发布订阅联调没有真 broker——挡板起一个 MQTT 3.1.1 broker 最小集
> （connect / publish / subscribe / QoS 入站握手 / retain / will / 账号鉴权）。
> **协议层挡板：无交易脚本**，扇出在单进程内存中完成。

## ① 适用

- 设备/应用侧 MQTT 客户端直连挡板（任何标准客户端都行）；
- 联调「上报 → 扇出给订阅者」「保留消息」「断线遗嘱」场景。

**不做**：集群桥接、TLS（mqtts 需前置终结）、clean session 持久化、retain 重启留存（内存态）。

## ② 前置

```bash
hutil build package                    # 一次性
hutil run mqttServer                   # 就绪判据：日志含「组件启动」
```

- 业务端口 **1883**（`hermitix.mqttServer.port`，MQTT 标准端口）；
- 无脚本目录——本模式不使用交易组；
- 鉴权：配置 `auth.users`（用户→密码表）非空才启用；缺省匿名可连。

## ③ 步骤

### 1. 用标准客户端（有 mosquitto 工具时）

```bash
# 终端 1：订阅（+ 通配命中单层）
mosquitto_sub -h 127.0.0.1 -p 1883 -t "sensors/+/temp"
# 终端 2：发布
mosquitto_pub -h 127.0.0.1 -p 1883 -t "sensors/dev1/temp" -m "24.5"
```

### 2. 离线最小客户端（无任何 MQTT 库时，Python 标准库直拼 wire）

```bash
python -c "import socket, struct
s = socket.create_connection(('127.0.0.1', 1883), timeout=8)
def rd():
    return s.recv(4096).hex(' ')
def mstr(x):
    return struct.pack('>H', len(x)) + x.encode()
# CONNECT（clean session，clientId=dev-1）
s.sendall(bytes([0x10, 12+5+len('dev-1')]) + mstr('MQTT') + bytes([4, 2, 0, 30]) + mstr('dev-1'))
print('CONNACK :', rd())   # 期望 20 02 00 00（rc=0）
# SUBSCRIBE sensors/+/temp（packetId=7, qos0）
s.sendall(bytes([0x82]) + bytes([7+2+len('sensors/+/temp')]) + b'\x00\x07' + mstr('sensors/+/temp') + bytes([0]))
print('SUBACK  :', rd())   # 期望 90 03 00 07 00（granted qos=0）
# PUBLISH（QoS0）
s.sendall(bytes([0x30]) + bytes([2+len('sensors/dev1/temp')+4]) + mstr('sensors/dev1/temp') + b'24.5')
print('PUBLISH :', rd())   # 收到自己订的帧 topic=sensors/dev1/temp payload=24.5
# PINGREQ
s.sendall(bytes([0xC0, 0x00]))
print('PINGRESP:', rd())   # 期望 d0 00"
```

### 3. 保留消息与遗嘱（可选）

- 发布时置 **retain** 标志（固定头 type 字节 0x31）→ broker 留存该 topic 最近一条；
  新订阅者订阅即收到补发；空 payload + retain = 清除保留；
- CONNECT flags bit2 置位登记 will → 客户端**异常断开**时 broker 代发遗嘱
  （优雅 DISCONNECT 不发）。

## ④ 验证

- CONNACK 为 `20 02 00 00`（session present=0, rc=0）；
- SUBACK 回显 packetId 且 granted qos=0（`90 03 00 07 00`）；
- PUBLISH 后订阅者收到完整帧（topic 与 payload 原样）；
- PINGREQ → PINGRESP（`d0 00`）。

## ⑤ 排障（按命中频率）

| 现象 | 最可能原因 | 处置 |
|---|---|---|
| CONNACK rc=4 后断开 | 配了 `auth.users` 且凭证不符 | 用户名密码匹配后重连；或清空 users 恢复匿名 |
| 订阅者收不到 | 通配符写法（`#` 必须结尾、`+` 只占一层） | 核对 topic filter；订阅与发布的 topic 逐字符比对 |
| QoS2 消息无 PUBREC | 入站 QoS2 走暂存握手（PUBREC/PUBREL/PUBCOMP）；出站恒 granted=0 | 挡板语义如此，见分册 §3 |
| 客户端要 TLS | 挡板无 TLS | 前置 TLS 终结（如 nginx stream）再转发 1883 |

## ⑥ 深入

- 报文实现/通配匹配/订阅存储：[08-MQTT挡板](../../开发手册/设计方案/挡板运行时/08-MQTT挡板.md)
- 监控指标（TPS/成功率）：[监控与压测定标](16-监控与压测定标.md)
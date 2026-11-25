# 15 · 扩展 Jar 服务化

> **场景**：手头有一段 **Java 逻辑**（加密机 SDK、报文组包器、老核心工具类）——
> 把 jar 丢进 `extensions/` 目录，挡板自动把它变成 HTTP/JSON 服务：**jar → 服务化，零配置**。

## ① 适用

- 联调需要调用真实 Java 库（国密/加密/组包），又不想写交易脚本包一层；
- 让被测系统用 HTTP 直接调「本来只能在 Java 里调」的能力。

**边界（必读）**：扩展 jar 里的类拥有 JVM 全部能力（文件/网络/线程/反射）——
能力开关**不是沙箱**；上传前确认来源可信；要真正隔离需一 jar 一进程。

## ② 前置

```bash
hutil build package
hutil run httpServer
```

```yaml
# application-httpServer.yaml（或环境变量 HERMITIX_EXT_ENABLED=true）
hermitix:
  httpServer:
    extensionsEnabled: true            # 默认关；true 才启用
    extensionsScanIntervalSeconds: 5   # jar 变更热扫间隔；0 = 只启动时装载一次
```

- jar 目录：`scripts/httpServer/extensions/`；仓库自带 `mybank-tools.jar` 可直接试；
- 不开开关时该功能**完全不介入**（管道与不加它时逐字节相同）。

## ③ 步骤

### 1. 放 jar

```bash
# 仓库自带样例：
ls scripts/httpServer/extensions/     # mybank-tools.jar
```

等热扫描（≤5s），日志出现装载行。

### 2. 看有哪些类/方法（自描述端点）

```bash
curl "http://127.0.0.1:11000/__api"
# JSON：列出每个类的公开方法、参数形状——不用翻 jar 的 javadoc
```

### 3. 调用（POST，类全限定名 + 方法名）

```bash
curl -X POST "http://127.0.0.1:11000/<类全限定名>/<方法名>" \
     -H "Content-Type: application/json" \
     -d '{"args":["入参1","入参2"]}'
# 期望：{"result":<返回值>} 或 {"error":{"...":...}}（方法抛异常时）
```

样例 jar 里是 `mybank.Tools`（工具方法演示）——以 `/__api` 返回的实际形状为准。

### 4. 更换 jar

同名覆盖或放入新 jar → 下个扫描周期自动重载（`extensionsScanIntervalSeconds`）。

## ④ 验证

- `/__api` 返回 JSON 类清单（含方法与入参形状）；
- POST 调用返回 `{"result":...}`；传错参数/方法抛错返回 `{"error":{...}}`；
- 换 jar 后 `/__api` 刷新为新类清单。

## ⑤ 排障（按命中频率）

| 现象 | 最可能原因 | 处置 |
|---|---|---|
| `/__api` 404 | `extensionsEnabled` 没开 | 配 true 并重启（开关是启动级） |
| 调用 404 | 类名没写**全限定名**（URL 路径就是类全限定名） | 从 `/__api` 复制准确的类路径 |
| 返回 error | 方法抛异常（参数不匹配/业务错） | 看 error 体与 jar 内实现；`args` 类型按 `/__api` 的形状传 |
| 换 jar 没生效 | 扫描间隔未到 / 间隔配 0（只启动时装载） | 等 `extensionsScanIntervalSeconds`；或重启 |
| 依赖冲突 | 扩展 jar 与挡板自身依赖同名类 | 扩展 jar 避免打包挡板已有的依赖（Netty/Jackson 等） |

## ⑥ 深入

- 服务化形态与安全边界：[快速开始 §5](../快速开始.md)
- jar 热装载与隔离建议：[多交易组与热加载](10-多交易组与热加载.md)
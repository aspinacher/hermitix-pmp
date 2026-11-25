# 08 · WAR 应用联调

> **场景**：被测系统依赖一个**现成的 Java Web 应用**（第三方 war 版 mock、老系统等）——
> 不用写任何脚本，把 war 丢进 `wars/` 目录，挡板用内嵌 Tomcat 把它当真应用跑起来。

## ① 适用

- 手里有可运行的 `*.war`（自研挡板页/第三方模拟器/被测依赖的 Web 应用）；
- 每个 war 一个独立端口、独立 Tomcat 实例，互相隔离。

**不做**：war 内脚本接管（war 自身即应答者）；CONNECT 隧道类场景见代理模式。

## ② 前置

```bash
hutil build package                    # 一次性
hutil run warServer                    # 就绪判据：18000 起 war 端口监听
```

- war 目录 `hermitix.warServer.warsDir`（缺省仓库根 `wars/`）；
- 端口：`ports.{war名}` 配置优先；否则 `basePort`（缺省 **18000**）起顺序自增、跳过已占用；
- 仓库自带 `wars/demo-war.war`——上线即部署，可直接跑通流程。

## ③ 步骤

### 1. 放 war（即放即部署）

```bash
# 仓库已带 demo-war.war；自己的 war 同样放这里
cp your-app.war wars/
```

等扫描（`scanIntervalSeconds: 5`），日志出现部署行后访问：

```bash
curl -i "http://127.0.0.1:18000/"          # demo-war 在 basePort 首位
```

### 2. 固定端口（推荐）

war 名 = 文件名去 `.war`。端口自增**重启后不保留**（从 basePort 重新分配）——
被测系统的目标地址要稳定就显式配置：

```yaml
# application-warServer.yaml
hermitix:
  warServer:
    ports:
      demo-war: 18100        # war 名 -> 固定端口
      your-app: 18200
```

### 3. 更换与下线

- **热更换**：同名 war 覆盖（mtime+大小变更）→ 自动 stop + 重部署，无需重启；
- **下线**：从 `wars/` 删除该 war → 自动停止；
- Windows 下原件不锁（Tomcat 挂的是临时目录副本），war 可自由替换。

## ④ 验证

- war 端口在听（demo-war 为 18000）；`curl` 拿到该应用自身的响应
（业务码非 200 也算在跑——应用行为由 war 自己决定）；
- 放第二个 war → 分到下一个端口（18000 起 +1，跳过已占用与已配置项）。

## ⑤ 排障（按命中频率）

| 现象 | 最可能原因 | 处置 |
|---|---|---|
| 重启后端口变了 | 端口自增不持久（W-2） | 生产必配 `ports.{war}` 固定端口 |
| 18000 打不开且无部署日志 | wars 目录指错（`warsDir`/启动 CWD） | 运行期 CWD 必须是仓库根；核 `warsDir` |
| 部署很慢 | 每 war 一个完整 Tomcat 实例（W-1，~几十 MB/个） | 正常；等监听再联调 |
| 非 war 文件没被部署 | 只有 `*.war` 后缀参与部署 | 改后缀 |
| 手动停过的 war 又起来了 | —— | 手动启停由运维接口控制，热扫描不会拉起手动停止的 war（W-3） |

## ⑥ 深入

- 部署模型/端口分配器/生命周期：[05-WAR挡板](../../开发手册/设计方案/挡板运行时/05-WAR挡板.md)
# 挡板运行时 · 05 WAR 挡板（第三方 war 直跑）

> **读者**：**挡板开发者**、**使用者 / 联调**
> 代码：`mock/war/`
> 上游：《平台公共/02-运行时骨架与脚本引擎》

---

## 1. 职责定位

**不用写脚本**的挡板形态：第三方 war 包直接当挡板跑——每个 war 一个内嵌 Tomcat 实例、独立端口（ROOT context），war 应用自身即挡板应答。适用场景：已有现成 war 版 mock/被测依赖，直接托管。

## 2. 进程与配置

| 项 | 值 |
|----|-----|
| 启动 | `--mode=warServer` |
| war 目录 | `hermitix.warServer.warsDir`（env `HERMITIX_WARS_DIR`，默认 `wars`）|
| 端口 | `ports.{warName}` 配置优先；否则 basePort=18000 起顺序自增、跳过已占用（策略类 `WarPortAllocator`）|
| 引擎 | `NullScriptEngine`（**不加载任何 Groovy 引擎链**，仅满足基类契约）|
| 扫描 | 单线程 `war-reload` 定时器；scriptDir 配置存在但不使用 |

## 3. 部署模型（EmbeddedWarRunner）

```
部署: 每 war 独立 Files.createTempDirectory("hermitix-war-{name}-") 工作目录
      war【复制到临时目录再挂载】—— Tomcat 锁定副本、原件可自由替换（Windows 文件锁规避）
      tomcat.addWebapp("", warCopy)  ROOT context
      tomcat.getConnector() 触发初始化 → 独立端口
热加载 reloadChanged(): 周期扫描 wars 目录 mtime+大小
      变更 war → stop + 重部署 / 新 war → 部署 / 消失 war → 停止（含清停止记忆）
      手动停止的 war → **不自动拉起**（跳过，直到 startWar）
停止 stop(name):   tomcat.stop()+destroy() + 递归删临时目录
手动启停（W-3，对齐 TCP 端口管理）:
      stopWar(name): 停止 + 记入 manualStopped；端口槽不释放
      startWar(name): 清停止标记 + 重新部署，**复用原端口**（端口随 war 名稳定，W-2）
观测 warStates(): war / port / started / manualStopped 快照（**含手动停止的 war**）
```

## 4. 生命周期与配置项

```yaml
hermitix:
  warServer:
    warsDir: wars
    basePort: 18000
    ports: {}          # war 名 → 固定端口（推荐生产显式配置）
    scanIntervalSeconds: 5
```

`shutdown()`：停 reload 定时器 → stopAll（逐 war stop+删临时目录）。

## 5. 测试

| 测试类 | 覆盖 |
|--------|------|
| WarIntegrationTest | 构造最小 war（web.xml+静态资源）→ EmbeddedWarRunner 挂载独立端口 → HTTP 请求验证 war 真实可服务；**手动启停**（停后热扫描不拉起 / 重启复用原端口 / 文件消失后 startWar 拒绝） |
| EmbeddedWarRunnerTest | 非 zip 的 `.war` 跳过不部署；war 目录不存在时 deployAll/reloadChanged/stopAll 静默无操作 |
| WarPortAllocatorTest | 端口分配策略（`WarPortAllocator`）：配置优先 / 非正数忽略 / 已分配复用（端口随 war 名稳定）/ 自增跳占用与跳配置保留 / 释放后取新槽 |

> 端口分配已抽成 `WarPortAllocator`（注入「是否占用」谓词，脱开 Tomcat），因此可独立单测（原 §5 缺口已闭）。

## 6. 已知限制与改进方向

| # | 限制 | 影响 | 改进 | 优先级 |
|---|------|------|------|--------|
| W-1 | 每 war 完整 Tomcat 实例 | 资源重（~几十 MB/实例） | 可接受（war 隔离是需求）；文档化容量预期 | 文档化 |
| W-2 | 端口自增不持久（重启后从 basePort 重新分配）| 重启后端口漂移、调用方配置失效 | **生产必配 `ports.{war}` 固定端口**；或持久化分配表 | 文档化（配置规范）|
| W-3 | ~~无 war 级手动启停 API（仅 stopAll）~~ **已解决** | — | 已加 `stopWar/startWar`（`EmbeddedWarRunner`）：手动停的 war 热扫描不自动拉起、重启复用原端口、`warStates()` 可见 manualStopped 标记；经 `WarServerStarter` 透出 | — |

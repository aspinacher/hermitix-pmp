---
name: hermitix-orbit-config-three-mechanisms
description: 平台配置（sys_config）的凭据分发有三套并存机制：storage/cache 走 SysConfigOverrides 冷加载、smtp 与 perf.sink 各按需直读；敏感键写错不会启动失败、只在首次使用时炸（S-170 根因）
metadata:
  node_type: memory
  type: project
---

`sys_config`（键→值字符串表）被**三套不同机制**消费，改任一处都要想到另两处：

| 域 | 读取方式 | 时机 |
|---|---|---|
| storage / cache | `SysConfigOverrides.apply()` 套到 `PlatformConfig`，经 `SwitchableFileStore` / `SwitchableCacheStore.reload()` | 启动 + 保存即时 |
| notify.smtp | `Notifier.configValue(ctx, key)` 直读表 | 每次发送 |
| perf.sink | `ExecutionClaim.configValue(ctx, key)` 直读表 | 每次 claim |

**凭据有分层优先**：smtp 是「渠道 config 优先、`sys_config` 兜底」；perf.sink 是「场景字段 → 平台配置 → 内置默认」（空串视为未覆盖）。同名键在两层都可能存在，改一处未必够。

## 为什么写错不会立刻炸（S-170 根因）

- **覆盖层没有校验层**：`SysConfigOverrides` 只管「非空就覆盖」，开关键（`storage.s3.enabled`）一开就权威生效。
- **前两域**靠 `reload()` 兜——`SwitchableFileStore.reload()` 已有「后端切换失败→**保留原后端 + `log.warn`**」的先例（`SwitchableFileStore.java:33-46`），所以配置错只刷一条 warn，**保存照样成功**。
- **smtp / sink** 更晚：`Notifier` 的 host 判空是 blank 语义（无 host → PENDING，不是失败），配错凭据要到**真发信**才 FAILED；sink 要到**真 claim** 才失败。
- 于是 5 对键被写成平台登录凭据（`admin`）时，**三个域同时静默全坏、启动不报错**——详见决策记录 `2026-11-01-配置凭据污染致三域静默故障.md`。

## 已有的正确范式（做自检时照它做，别另造）

1. **`env:` 引用**（TD-4，`SinkSecret.resolve`）：库里存 `env:PERF_SINK_SECRET` 指针、明文不进库，下发时才解析。**敏感值应优先引导用这个形态**。
2. **形状校验的插入点**：`SystemRoutes` 的 `PUT /api/v1/system/config`（`requireAdmin` 之后、`configStore.putAll(values)` 之前）——那是平台级配置写的**唯一收口**。
3. **保留原后端 + warn**：上面 `reload()` 那个分支。

**How to apply**：给 `sys_config` 加任何校验 / 探活，先确认它落在三套机制里的哪一套、以及是否有第二层（渠道 / 场景）能盖住它。

关联：[[hermitix-orbit-no-hardcode]]（兜底须可被数据压制 + 配自检）、[[hermitix-orbit-plugin-system]]、
[[hermitix-orbit-verify-deployed-artifact]]（改配置后要认清跑着的那一份）。

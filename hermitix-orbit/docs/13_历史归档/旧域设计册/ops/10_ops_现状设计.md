# 10 · ops 现状设计（ops 域）

> S-312 P3：从代码反提的现状设计（plugin.json / sql/ / frontend/ 自动提取）。
> 最后核对: 2026-11-22 · 详细八节设计待按模板补齐。

## 一、接口设计（32 条路由）

| method | path | 权限 |
|---|---|---|
| GET | `/api/v1/ops/resources` | ops:view |
| GET | `/api/v1/ops/resources/{plural}` | ops:view |
| POST | `/api/v1/ops/resources/{plural}` | ops:action |
| GET | `/api/v1/ops/resources/{plural}/{name}` | ops:view |
| PATCH | `/api/v1/ops/resources/{plural}/{name}` | ops:action |
| DELETE | `/api/v1/ops/resources/{plural}/{name}` | ops:action |
| POST | `/api/v1/ops/pipelines/{id}/run` | ops:pipeline |
| GET | `/api/v1/ops/runs/{runId}` | ops:view |
| DELETE | `/api/v1/ops/runs/{runId}` | ops:pipeline |
| POST | `/api/v1/ops/agent/claim` | 登录 |
| POST | `/api/v1/ops/agent/result` | 登录 |
| GET | `/api/v1/public/artifacts/{token}` | 匿名 |
| POST | `/api/v1/engine-installs` | ops:action |
| GET | `/api/v1/engine-installs/deployments` | ops:view |
| POST | `/api/v1/engine-installs/{id}/reconcile` | ops:action |
| DELETE | `/api/v1/engine-installs/{id}` | ops:action |
| GET | `/api/v1/ops/pools` | pool:view |
| POST | `/api/v1/ops/pools` | pool:manage |
| GET | `/api/v1/ops/pools/{id}` | pool:view |
| PUT | `/api/v1/ops/pools/{id}` | pool:manage |
| DELETE | `/api/v1/ops/pools/{id}` | pool:manage |
| GET | `/api/v1/ops/pools/{id}/usages` | pool:view |
| GET | `/api/v1/ops/interpreters` | 登录 |
| POST | `/api/v1/ops/interpreters` | 登录 |
| GET | `/api/v1/ops/interpreters/{id}` | 登录 |
| PUT | `/api/v1/ops/interpreters/{id}` | 登录 |
| DELETE | `/api/v1/ops/interpreters/{id}` | 登录 |
| GET | `/api/v1/ops/device-types` | 登录 |
| POST | `/api/v1/ops/device-types` | 登录 |
| GET | `/api/v1/ops/device-types/{id}` | 登录 |
| PUT | `/api/v1/ops/device-types/{id}` | 登录 |
| DELETE | `/api/v1/ops/device-types/{id}` | 登录 |

## 二、表结构（11 张表）

- `ops_device_type`
- `ops_node`
- `ops_action`
- `ops_interpreter`
- `ops_pipeline`
- `ops_run`
- `ops_pool`
- `ops_pool_node`
- `ops_pool_sched`
- `ops_resource`
- `ops_resource_kind`

## 三、前端页面（2 页）

- `OpsResourceBrowser.tsx`
- `OpsResourcesRedirect.tsx`

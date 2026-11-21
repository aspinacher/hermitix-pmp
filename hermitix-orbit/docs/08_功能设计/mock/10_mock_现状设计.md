# 10 · mock 现状设计（mock 域）

> S-312 P3：从代码反提的现状设计（plugin.json / sql/ / frontend/ 自动提取）。
> 最后核对: 2026-11-22 · 详细八节设计待按模板补齐。

## 一、接口设计（15 条路由）

| method | path | 权限 |
|---|---|---|
| GET | `/api/v1/mock-instances` | mock:view |
| POST | `/api/v1/mock-instances` | mock:manage |
| GET | `/api/v1/mock-runtimes` | mock:view |
| GET | `/api/v1/mock-instances/{id}` | mock:view |
| PUT | `/api/v1/mock-instances/{id}` | mock:manage |
| DELETE | `/api/v1/mock-instances/{id}` | mock:manage |
| GET | `/api/v1/mock-instances/{instanceId}/rules` | mock:view |
| POST | `/api/v1/mock-instances/{instanceId}/rules` | mock:manage |
| PUT | `/api/v1/mock-instances/{instanceId}/rules/{id}` | mock:manage |
| DELETE | `/api/v1/mock-instances/{instanceId}/rules/{id}` | mock:manage |
| GET | `/api/v1/mock-instances/{id}/package` | mock:view |
| POST | `/api/v1/mock-instances/{id}/status` | mock:manage |
| POST | `/api/v1/mock-instances/{id}/dispatched` | mock:manage |
| GET | `/api/v1/mock-instances/{id}/conf` | mock:view |
| PUT | `/api/v1/mock-instances/{id}/conf` | mock:manage |

## 二、表结构（5 张表）

- `mock_runtime`
- `mock_instance`
- `mock_rule`
- `mock_env_pool`
- `mock_env_pool_node`

## 三、前端页面（7 页）

- `MockEnvPoolDrawer.tsx`
- `MockInstanceForm.tsx`
- `MockInstanceStatus.tsx`
- `MockInstanceWizard.tsx`
- `MockList.tsx`
- `MockRedirect.tsx`
- `MockScriptIde.tsx`

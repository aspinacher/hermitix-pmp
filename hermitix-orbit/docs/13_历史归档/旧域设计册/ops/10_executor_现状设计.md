# 10 · executor 现状设计（ops 域）

> S-312 P3：从代码反提的现状设计（plugin.json / sql/ / frontend/ 自动提取）。
> 最后核对: 2026-11-22 · 详细八节设计待按模板补齐。

## 一、接口设计（7 条路由）

| method | path | 权限 |
|---|---|---|
| GET | `/api/v1/nodes` | executor:view |
| POST | `/api/v1/nodes` | executor:manage |
| POST | `/api/v1/nodes/{nodeId}/online` | executor:manage |
| POST | `/api/v1/nodes/{nodeId}/offline` | executor:manage |
| POST | `/api/v1/nodes/{nodeId}/maintenance` | executor:manage |
| POST | `/api/v1/nodes/register` | executor:manage |
| POST | `/api/v1/nodes/{nodeId}/heartbeat` | executor:manage |

## 二、表结构（1 张表）

- `executor_node`

## 三、前端页面（1 页）

- `NodeList.tsx`

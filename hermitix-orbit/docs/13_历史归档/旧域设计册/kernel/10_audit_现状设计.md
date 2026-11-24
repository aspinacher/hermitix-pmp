# 10 · audit 现状设计（kernel 域）

> S-312 P3：从代码反提的现状设计（plugin.json / sql/ / frontend/ 自动提取）。
> 最后核对: 2026-11-22 · 详细八节设计待按模板补齐。

## 一、接口设计（2 条路由）

| method | path | 权限 |
|---|---|---|
| GET | `/api/v1/audit-logs` | system:audit:view |
| POST | `/api/v1/audit-logs/purge` | system:audit:purge |

## 二、表结构（1 张表）

- `audit_log`

## 三、前端页面（1 页）

- `AuditLogList.tsx`

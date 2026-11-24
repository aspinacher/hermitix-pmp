# 10 · rbac 现状设计（kernel 域）

> S-312 P3：从代码反提的现状设计（plugin.json / sql/ / frontend/ 自动提取）。
> 最后核对: 2026-11-22 · 详细八节设计待按模板补齐。

## 一、接口设计（16 条路由）

| method | path | 权限 |
|---|---|---|
| GET | `/api/v1/users` | system:user:manage |
| GET | `/api/v1/users/{id}` | system:user:manage |
| POST | `/api/v1/users` | system:user:manage |
| PUT | `/api/v1/users/{id}` | system:user:manage |
| DELETE | `/api/v1/users/{id}` | system:user:manage |
| POST | `/api/v1/users/{id}/reset-password` | system:user:manage |
| GET | `/api/v1/roles` | system:role:manage |
| POST | `/api/v1/roles` | system:role:manage |
| PUT | `/api/v1/roles/{id}` | system:role:manage |
| DELETE | `/api/v1/roles/{id}` | system:role:manage |
| POST | `/api/v1/roles/{id}/permissions` | system:role:manage |
| GET | `/api/v1/departments` | system:department:manage |
| GET | `/api/v1/departments/options` | 登录 |
| POST | `/api/v1/departments` | system:department:manage |
| PUT | `/api/v1/departments/{id}` | system:department:manage |
| DELETE | `/api/v1/departments/{id}` | system:department:manage |

## 二、表结构（3 张表）

- `sys_role`
- `sys_permission`
- `sys_role_permission`

## 三、前端页面（3 页）

- `DepartmentList.tsx`
- `RoleList.tsx`
- `UserList.tsx`

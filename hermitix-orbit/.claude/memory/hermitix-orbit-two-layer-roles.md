---
name: hermitix-orbit-two-layer-roles
description: "hermitix-orbit 两层角色模型（系统角色管平台 / 项目角色管项目，有效权限＝并集）+ 权限点作用域 PLATFORM/PROJECT"
metadata:
  node_type: memory
  type: project
---

hermitix-orbit 权限分**两层角色**：**有效权限 = 系统角色的权限点 ∪ 当前项目的项目角色的权限点**。

- **系统角色**（`sys_role` / `sys_user_role`，rbac 插件）管**平台**；**项目角色**
  （`sys_project_role` / `sys_project_role_permission`，内核表）管**项目**，成员在 `sys_project_member`。
- 权限点有**作用域**：清单 `permissions[].scope` ∈ `PLATFORM` / `PROJECT`（缺省 PROJECT；没写时 `system:` 前缀判 PLATFORM）。
- **项目角色只能拿 PROJECT 级权限点**（会过滤）——否则把平台级权限勾给项目角色就是提权漏洞。
- 校验在 `RequestHandler`：把项目角色权限点算好传给 `Authenticator.hasAuthority(...)`。前端 `AuthContext.hasPermission`
  并入项目权限点；切工作空间后拉 `GET /api/v1/projects/{slug}/my-permissions` 刷新。
- 项目角色由内核 `ProjectRoleRoutes`（`/api/v1/project-roles`，需平台管理员）维护。

关联：[[hermitix-orbit-plugin-system]]。

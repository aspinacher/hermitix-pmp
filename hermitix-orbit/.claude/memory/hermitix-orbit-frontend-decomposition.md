---
name: hermitix-orbit-frontend-decomposition
description: 前端「页面按配置组装」的三层模型——外壳(S-58 已有)·页面版面(配置)·块(插件提供)；通用块的通用性在「实体」不在「布局骨架」；前后端分离的支点是 StaticFiles 外部目录 + CORS + 运行时配置注入
metadata:
  node_type: memory
  type: project
---

用户 2026-11-08~09 定的方向（登记 **S-232**）：**前后端完全分离部署** · **页面由配置动态组装** ·
**通用布局抽象成组成页面的基础元素**。

**三层模型**（配置决定结构，代码决定内容——与 S-58 的「布局＝数据」同一条线，只是从外壳向页内延伸）：

| 层 | 谁提供 | 形态 |
|---|---|---|
| 外壳（顶栏/左栏/标签页） | 宿主 | `LayoutPayload`（**S-58 已有**） |
| **页面版面** | **配置** | `PageLayout`：`single`/`split`/`master-detail`/`tabs`/`list` |
| **块** | 插件 | `frontend.blocks[]` + 前端块注册表（与页面注册表同一套 `import.meta.glob` 机制、**两张表**：页面的 key 是路由标识、块的 key 是配置引用标识） |

**「通用」的真意是抽象成「实体」**，不是抽象成布局骨架：通用块 `entity.list` 让配置只说
「**哪个实体、哪些列、哪些筛选**」；配套**实体注册表**（「实体名 → 取数路径 + 默认列」），
配置只引用实体名、**不碰数据访问**。**业务色**（便签色板/图表序列色/状态色）**不是主题色**，
改成令牌反而丢语义。

**前后端分离的现状与支点**（2026-11-09 核）：
- ✅ **支点**：`StaticFiles` **外部目录优先**（`WEB_DIR` 环境变量）⇒ 前端产物可放 jar 外；
- ✅ **认证不用 Cookie**（令牌在 sessionStorage + Bearer 头）⇒ 分离后**不需要** `credentials`；
- ✅ **前端用相对路径**（`/api/v1/…`）⇒ 只需知道「后端在哪」；
- ❌ **零 CORS**（已补 `CorsPolicy`：预检在管线最前面应答 204、来源取环境变量 ∪ `sys_config` **并集**、
  **每次请求重读**⇒ 改配置即时生效）；
- ❌ **「来源二义」真断裂**：三处 `window.location.origin` 里 **`PlanDetail.tsx:113` 的 webhook 地址
  语义上是后端**，分离后会拼成前端域名 ⇒ 需下发「后端基地址」；
- ⚠️ **插件前端 26114 行（宿主 3 倍）编译期收进宿主 bundle** ⇒ 分离部署与「单次 Vite 构建」是同一枚
  硬币两面 ⇒ **与 T-18 的 P1 是同一件事**（Vite 多 entry + import map）。

**主题**（S-232 P2 已落地）：antd 6 的 `theme` 机制内置（`algorithm` 一行切暗色、`token` 一行换主色），
此前**全站恒亮色且无任何暗色实现**；主题＝「**算法 × 令牌**」两层都做成配置（`mode`/`primary`/`compact`/`radius`），
`sys_config` 存平台默认 + **用户级覆盖**（localStorage 按用户 id 隔离），入口在用户菜单「外观」。

关联：[[hermitix-orbit-static-asset-staleness]]、[[hermitix-orbit-frontend-verification]]、[[hermitix-orbit-two-layer-roles]]、[[hermitix-orbit-no-hardcode]]。

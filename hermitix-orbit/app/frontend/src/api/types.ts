/**
 * 后端接口的数据模型。
 *
 * <p>都是后端 `Result<T>` 里 `data` 的形状；统一响应信封（`Envelope`）、分页（`PageData`）与插件页面契约
 * （`PluginPageProps` / `PluginPages`）在共享包 `@hermitix-orbit/plugin-ui` 里，这里不重复定义。</p>
 */
export type { PageData } from '@hermitix-orbit/plugin-ui'

/** 当前登录用户（`GET /api/v1/auth/me`） */
export interface CurrentUser {
  userId: number
  username: string
  nickname?: string
  email?: string
  phone?: string
  department?: string
  /** 头像：图片 URL 或 data URL；空则用默认头像 */
  avatar?: string
  roles: string[]
  roleNames?: string[]
  permissions: string[]
}

/** 菜单项（`GET /api/v1/plugins/menus`）：由已启用插件贡献 */
export interface MenuItem {
  key: string
  title: string
  path?: string
  icon?: string
  order?: number
  permission?: string
  /** 挂到宿主的某分组下（如 `settings` → 「系统设置」）；缺省为一级菜单 */
  parent?: string
  /** 按工作类型覆盖标题（如性能测试下「测试用例」显示为「性能场景」） */
  titleByType?: Record<string, string>
  /** 只在列出的工作类型下显示；缺省为所有类型都显示 */
  workTypes?: string[]
  children?: MenuItem[]
}

/** 插件路由（`GET /api/v1/plugins/frontends` 里每项的一页） */
export interface PluginRoute {
  /** 路由 key：宿主据此在**构建期注册表**里找到页面组件（`app/modules/<id>/frontend/src/pages.ts`） */
  key: string
  path: string
  title?: string
  permission?: string
  /** 匿名路由：未登录也能访问（如文档分享链接）——宿主把它挂在登录墙之外，且不做工作空间前缀 */
  anonymous?: boolean
  /**
   * **平台级页面**：内容不按项目隔离（如 用户管理 / 角色管理 / 审计日志 / 运维中心）。
   * 宿主据此**不再要求先选项目**，接口也不做工作空间前缀。
   */
  platform?: boolean
  /**
   * 只在列出的**工作类型**下出现（不写 = 全类型）。被「项目管理」页签容器用来决定这一页签显不显示
   * （与菜单声明里的同名字段一个口径）。
   */
  workTypes?: string[]
}

/** 插件前端贡献（`GET /api/v1/plugins/frontends`） */
export interface PluginFrontend {
  id: string
  name: string
  routes: PluginRoute[]
}

/**
 * **布局方案**（S-58）：布局是**数据**，不是写死的代码。
 *
 * <p>见 `08_设计文档/08_布局方案.md`（十套形态）与 `09_布局配置.md`（机制）。外壳按
 * `GET /api/v1/layout/active` 下发的编排渲染——改布局只改数据，不改代码。</p>
 */

/** 编排里的一条菜单项：`key` 指向 catalog 里的菜单（菜单本身仍在插件清单里，方案只决定怎么摆） */
export interface LayoutItem {
  /** 菜单 key（catalog 里的 key）；`type:xxx` 形式的是「类型节点」（不是菜单） */
  key: string
  label?: string
  /** 覆盖图标（组件名，如 `BugOutlined`） */
  icon?: string
  /** 目标路径；缺省取 catalog 里该菜单的路径 */
  target?: string
  order?: number
  hidden?: boolean
  /** 子项（类型▸分段 的树形结构） */
  children?: LayoutItem[]
  /** 类型节点绑定的工作类型（点它切工作空间的第三维） */
  type?: string
  /**
   * 该条目只在**这些工作类型**下出现（缺省＝任何类型都出现）——
   * 供「顶栏＝当前类型工作台」用（S-141）：把某类型的页面组摆进顶栏，随右上角切换器显隐。
   */
  workTypes?: string[]
  /** 宿主内置元素（工作空间切换器 / 搜索按钮），不是菜单 */
  builtin?: boolean
}

/** 编排里的一组（左侧栏分组） */
export interface LayoutGroup {
  title: string
  items: LayoutItem[]
}

/** 编排的区域定义 */
export interface LayoutRegions {
  top?: { items?: LayoutItem[] }
  sider?: {
    width?: number
    collapsible?: boolean
    defaultCollapsed?: boolean
    /** 左栏是一棵可折叠树（方案 4 的类型▸分段） */
    tree?: boolean
    groups?: LayoutGroup[]
  }
  /** ⌘K 命令面板 */
  command?: { enabled?: boolean }
  /** IDE 式标签页多开 */
  tabs?: { enabled?: boolean }
}

/** 一套布局方案的**编排内容**（`payload` 解析后） */
export interface LayoutPayload {
  kind?: string
  /** 首页形态：dashboard（仪表盘）/ portal（门户卡片）/ 默认首页 */
  home?: string
  regions?: LayoutRegions
  interactions?: { density?: string; hoverPeek?: boolean; splitView?: boolean; workspaceSwitcher?: string; firstDayGuide?: string }
  theme?: { density?: string; brandInHeader?: boolean }
}

/** 布局方案（`GET /api/v1/layout/schemes` 的项 / `active` 的数据） */
export interface LayoutScheme {
  id?: number
  code: string
  name: string
  /** 端维度：pc / mobile / app */
  client?: string
  /** 作用域：PLATFORM / ROLE / PROJECT / USER */
  scope?: string
  /** 归属标识（`user:12` / `project:3` / `role:ADMIN`） */
  owner?: string | null
  /** 编排内容（字符串 JSON；`active` 返回的已带 `payload`） */
  payload?: string
  isDefault?: boolean
  builtin?: boolean
}

/** 可编排的菜单清单（`GET /api/v1/layout/catalog`） */
export interface LayoutCatalogItem {
  key: string
  label: string
  path?: string
  icon?: string
  permission?: string
  parent?: string
  order?: number
  /** 该入口归属的工作类型（清单 `menus[].workTypes` / `frontend.routes[].workTypes`）——
   *  「当前类型」组按它过滤（S-80）：页面属于哪个类型由插件声明，不由前端写死 */
  workTypes?: string[]
  /** 宿主内置入口（设置页 / 类型节点），不在插件清单里 */
  builtin?: boolean
}

/** 插件信息（`GET /api/v1/plugins`；仅平台管理员可见） */
export interface PluginInfo {
  id: string
  name?: string
  version?: string
  description?: string
  vendor?: string
  /** 来源：ARCHIVE（插件包）/ CLASSPATH（开发测试态） */
  source?: string
  enabled: boolean
  loaded: boolean
  /** 装载失败原因；成功时为 null */
  error?: string
  permissionCount?: number
  /** 贡献的前端页面（路由）数量 */
  frontendPageCount?: number
}

/** 系统状态（`GET /api/v1/system/info`） */
export interface SystemInfo {
  version: string
  buildTime?: string
  /** 进程启动时间（epoch 毫秒） */
  startTime?: number
  database: string
  redisEnabled: boolean
  profiles: string[]
  plugins: { total: number; enabled: number }
  /**
   * **插件能力面**：这个部署支持哪些插件操作，插件管理页据此显示 / 隐藏右上角入口。
   *
   * <p>三分支（Java / Go / Rust）共用同一份前端，而插件机制不同：Java 的插件是可热装载的 jar
   * （上传安装 / 远程市场 / 重扫目录都成立）；Go / Rust 的插件编译进二进制，那三个操作要么没有
   * 对应接口、要么（重扫）是「能调通但没效果」的假动作。故由后端下发事实，前端不猜测。</p>
   *
   * <p>标可选是**向前兼容**：后端未下发该字段时（老版本）读到的 undefined 一律按「不支持」处理。</p>
   *
   * <p>注意这只是 UI 可见性，不是权限——真正的门在后端那几个接口的权限控制上。</p>
   */
  pluginCaps?: PluginCaps
}

/** 插件能力面（后端 `system/info` 下发；字段缺失视为不支持） */
/** S-310：插件 = jar 拆分——装插/市场/热加载已移除，三值恒 false（保留字段以兼容 system/info 契约）。 */
export interface PluginCaps {
  /** 能上传安装插件包 */
  upload: false
  /** 有远程插件市场（列 / 装） */
  market: false
  /** 「重新扫描」能发现新插件（否则 reload 只是重载既有插件，扫不出新东西） */
  rescan: false
}

/** 一条接口路由（`GET /api/v1/system/apis`）：宿主「接口清单」页的数据 */
export interface ApiRoute {
  method: string
  path: string
  /** 所需权限码；null/空表示登录即可 */
  permission?: string | null
  /** 是否匿名放行（登录、健康检查这类） */
  anonymous: boolean
  /** 来源：`kernel`（内核）或贡献该接口的插件 id */
  source: string
}

/** 品牌信息（`GET /api/v1/system/branding`，匿名）：登录页与页头共用 */
export interface Branding {
  name: string
  /** 系统 Logo：图片 URL 或 data URL；空则用内置默认 */
  logo: string
  welcome: string
}

/** 被测系统（`GET /api/v1/systems`，分页）：工作空间的顶层维度 */
export interface SutSystem {
  id: number
  name: string
  code: string
  description?: string
  status?: string
  /** 该系统下的项目数（列表页展示用） */
  projectCount?: number
}

/** 当前用户可切换的项目（`GET /api/v1/me/projects` / `GET /api/v1/projects`，均为分页） */
export interface MyProject {
  id: number
  slug: string
  name: string
  visibility: 'PUBLIC' | 'PRIVATE'
  systemId: number
  systemName?: string
  /** 我在该项目的角色；非成员（公开项目）为 null */
  role?: string | null
  /** 成员数（项目列表接口给） */
  memberCount?: number
  updateTime?: string
}

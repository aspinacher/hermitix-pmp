import { useCallback, useEffect, useMemo, useState } from 'react'
import { Outlet, useLocation, useNavigate } from 'react-router-dom'
import { setMarkdownEngine, DEFAULT_ENGINE, setErrorDisplayMode, resolveErrorDisplayMode } from '@hermitix-orbit/plugin-ui'
import { Layout, Menu, Space, Tabs, Tooltip, Button, theme, type MenuProps } from 'antd'
import { useTheme } from '../theme/ThemeProvider'
import {
  ApartmentOutlined,
  ApiOutlined,
  AppstoreOutlined,
  DashboardOutlined,
  LayoutOutlined,
  MenuFoldOutlined,
  MenuUnfoldOutlined,
  ProjectOutlined,
  SearchOutlined,
  SettingOutlined,
  TeamOutlined,
} from '@ant-design/icons'
import { http } from '../api/http'
import { useAuth } from '../auth/AuthContext'
import { useProject } from '../project/ProjectContext'
import UserMenu from './UserMenu'
import MenuSearch from './MenuSearch'
import HeaderTools from './HeaderTools'
import WorkspaceSwitcher from './WorkspaceSwitcher'
import BrandMark from './BrandMark'
import {
  findItem,
  legacyPayload,
  parsePayload,
  resolveLayout,
  type ResolvedGroup,
  type ResolvedItem,
} from './layoutModel'
import { MENU_ICONS, OPEN_TABS_KEY, SETTINGS_KEY, SIDEBAR_COLLAPSED_KEY } from './menuModel'
import type {
  Branding,
  LayoutCatalogItem,
  LayoutScheme,
  MenuItem,
} from '../api/types'

const { Header, Sider, Content } = Layout

/**
 * **界面密度**（方案 `interactions.density`）：紧凑档压小菜单行高与分组标题。
 *
 * <p>只作用于**外壳自己的菜单**（用作用域类名，不碰全局 token、也不影响插件页面内容）——
 * 密度是「外壳的观感」，插件内容该多大还是多大。</p>
 */
const DENSITY_CSS = `
.hermitix-orbit-density-compact .ant-layout-header .ant-menu-item { line-height: 32px; font-size: 13px; }
.hermitix-orbit-density-compact .ant-layout-sider .ant-menu-item { height: 28px; line-height: 28px; font-size: 13px; margin-block: 2px; }
.hermitix-orbit-density-compact .ant-layout-sider .ant-menu-item-group-title { padding-block: 4px; font-size: 12px; }
.hermitix-orbit-density-compact .ant-layout-sider .ant-menu-submenu-title { height: 28px; line-height: 28px; font-size: 13px; }
`

/**
 * 应用外壳：**顶栏 + 左侧栏 + 内容区**。
 *
 * <p><b>布局是数据</b>（S-58）：外壳不再写死分组与顶栏条目，而是按**当前生效的布局方案**渲染——
 * 方案来自 `GET /api/v1/layout/active`（后端按 USER > PROJECT > ROLE > PLATFORM 解析）。
 * 取不到（老库 / 接口报错）则回落到**清单驱动的默认编排**（{@link legacyPayload}），
 * 行为与改造前一致——机制上线不改变既有观感。</p>
 *
 * <p>方案里的菜单项**只决定怎么摆**，不决定能不能进：渲染前仍按权限过滤
 * （后端下发的 catalog 已按权限过滤，前端再按「catalog 里没有就跳过」兜一层）。</p>
 */
export default function AppLayout() {
  const { user, isAdmin, hasPermission } = useAuth()
  /** 当前工作类型：决定顶部「业务模块」按哪套界面呈现（标题随类型变化） */
  const { current, workType, setWorkType } = useProject()
  /** 平台 antd 主题令牌（S-232 P2）：配色一律取它，**不写死颜色**——暗色模式才跟得上 */
  const { token } = theme.useToken()
  /** 当前是否暗色（S-232 P2）：左栏等「按明暗分别设样式」的地方要用 */
  const { dark } = useTheme()
  const navigate = useNavigate()
  const location = useLocation()
  const [contributed, setContributed] = useState<MenuItem[]>([])
  /** 已启用插件实际提供的**路由路径**——「平台内置入口」据此显示：插件没这页就不显示条目 */
  const [routePaths, setRoutePaths] = useState<Set<string>>(new Set())
  /** 品牌（系统名称 / Logo）：来自基础配置的公开快照，取不到用内置默认 */
  const [branding, setBranding] = useState<Branding>({ name: 'hermitix-orbit', logo: '', welcome: '' })
  /** 左侧栏是否折叠（本机记住；折叠后只留图标，悬停出提示） */
  const [collapsed, setCollapsed] = useState(() => localStorage.getItem(SIDEBAR_COLLAPSED_KEY) === 'true')
  const [menuSearchOpen, setMenuSearchOpen] = useState(false)
  /** **生效的布局方案**（编排内容）；null = 还没取到 / 取不到 → 用清单默认编排 */
  const [scheme, setScheme] = useState<LayoutScheme | null>(null)
  /** 可编排的菜单清单（catalog）：方案里的 key 在这里查路径与图标 */
  const [catalog, setCatalog] = useState<LayoutCatalogItem[]>([])

  function onCollapse(value: boolean) {
    setCollapsed(value)
    localStorage.setItem(SIDEBAR_COLLAPSED_KEY, String(value))
  }

  useEffect(() => {
    http
      .get<MenuItem[]>('/api/v1/plugins/menus')
      .then(setContributed)
      .catch(() => setContributed([]))
    // 插件路由（「平台内置入口」据此判存在：看板/会议/… 不靠菜单下发，只靠路由声明）
    http
      .get<{ routes?: { path: string }[] }[]>('/api/v1/plugins/frontends')
      .then((plugins) => {
        const paths = new Set<string>()
        ;(plugins ?? []).forEach((plugin) => (plugin.routes ?? []).forEach((route) => paths.add(route.path)))
        setRoutePaths(paths)
      })
      .catch(() => setRoutePaths(new Set()))
    http
      .get<Branding>('/api/v1/system/branding')
      .then(setBranding)
      .catch(() => setBranding({ name: 'hermitix-orbit', logo: '', welcome: '' }))
    // 长文本编辑器引擎 + 报错展示方式：按「系统设置 › 基础配置」注入全局（缺省 vditor / banner），切换即时生效
    http
      .get<Record<string, string>>('/api/v1/system/config')
      .then((config) => {
        setMarkdownEngine(config['editor.engine'] ?? DEFAULT_ENGINE)
        // S-23：报错展示方式（banner 默认不打断 / notification 停留到关 / silent 静默）
        setErrorDisplayMode(resolveErrorDisplayMode(config['ui.error.display']))
      })
      .catch(() => setMarkdownEngine(DEFAULT_ENGINE))
  }, [user])

  /**
   * 生效方案：取不到就**留 null**——外壳按清单默认编排渲染。
   *
   * <p>不静默吞错：接口失败时退回旧行为（内容不缺），方案本身的告警由设计器页展示。</p>
   *
   * <p><b>带上当前项目 slug</b>：后端按 USER > PROJECT > ROLE > PLATFORM 解析生效方案，
   * PROJECT 档要靠它命中（布局端点不在 {@code /projects/{slug}/…} 路径下，
   * 后端拿不到路径里的项目，只能由前端显式传）。</p>
   */
  useEffect(() => {
    http
      .get<LayoutScheme>('/api/v1/layout/active', current?.slug ? { project: current.slug } : undefined)
      .then(setScheme)
      .catch(() => setScheme(null))
    http
      .get<LayoutCatalogItem[]>('/api/v1/layout/catalog')
      .then((rows) => setCatalog(rows ?? []))
      .catch(() => setCatalog([]))
  }, [user, current?.slug])

  /**
   * 渲染用的布局：方案有编排就用方案的，否则用清单默认编排。
   *
   * <p>catalog 为空（接口未就绪）时，解析会把菜单项全判为「不存在」而跳过——
   * 那会让左栏空掉。故此时**用 catalog 的兜底**：把插件下发的菜单补成 catalog
   * （同源数据，只是形状不同），保证外壳在接口未就绪时仍渲染出完整导航。</p>
   */
  const effectiveCatalog = useMemo<LayoutCatalogItem[]>(() => {
    if (catalog.length > 0) {
      return catalog
    }
    return contributed.map((menu) => ({
      key: menu.key,
      label: menu.title,
      path: menu.path,
      icon: menu.icon,
      permission: menu.permission,
      parent: menu.parent,
      order: menu.order,
    }))
  }, [catalog, contributed])

  const resolved = useMemo(() => {
    const payload = scheme?.payload ? parsePayload(scheme.payload) : legacyPayload()
    return resolveLayout(payload, effectiveCatalog, workType)
  }, [scheme, effectiveCatalog, workType])

  const layout = resolved.layout

  /** 折叠态**悬停临时展开**（方案 `interactions.hoverPeek`）：鼠标进左栏临时展开、移出复原 */
  const [peek, setPeek] = useState(false)
  /** 界面密度类名（紧凑档压小菜单行高；只作用外壳菜单，不碰插件页面） */
  const densityClass = layout.density === 'compact' ? 'hermitix-orbit-density-compact' : ''

  /**
   * 左栏**初始**收起：本机没手动选过折叠态时，采用方案里的 `defaultCollapsed`。
   * 用户一旦点过折叠把手（本机有记录），以用户的为准——方案只决定「第一次长什么样」。
   */
  useEffect(() => {
    if (localStorage.getItem(SIDEBAR_COLLAPSED_KEY) === null) {
      setCollapsed(Boolean(layout.sider.defaultCollapsed))
    }
  }, [layout.sider.defaultCollapsed])

  /** 品牌区（点击回首页）——位置由方案 `theme.brandInHeader` 决定：顶栏（缺省）或左栏顶部 */
  const brandNode = <BrandMark branding={branding} />

  /**
   * **IDE 式标签页**（方案 `tabs.enabled`）：内容区上方一排「已打开页面」，可切换 / 关闭。
   *
   * <p>本机记住（sessionStorage）：刷新不丢，关标签即从列表移除；关掉当前页则回首页，
   * 不会留在空白内容区。标题按路径在编排里找文案，找不到用路径本身。</p>
   */
  const [openTabs, setOpenTabs] = useState<string[]>(() => {
    try {
      const raw = sessionStorage.getItem(OPEN_TABS_KEY)
      return raw ? (JSON.parse(raw) as string[]) : []
    } catch {
      return []
    }
  })
  useEffect(() => {
    if (!layout.tabs) {
      return
    }
    setOpenTabs((prev) => (prev.includes(location.pathname) ? prev : [...prev, location.pathname]))
  }, [layout.tabs, location.pathname])
  useEffect(() => {
    sessionStorage.setItem(OPEN_TABS_KEY, JSON.stringify(openTabs))
  }, [openTabs])
  const tabLabelOf = (path: string) => {
    const hit = [...layout.top, ...layout.sider.groups.flatMap((group) => group.items)]
      .find((item) => (item.path ?? pathByKey.get(item.key)) === path)
    return hit?.label ?? path
  }

  /** 菜单 key → 目标路径（点击跳转用）：catalog 优先，其次插件下发 */
  const pathByKey = useMemo(() => {
    const map = new Map<string, string>()
    effectiveCatalog.forEach((item) => {
      if (item.path) {
        map.set(item.key, item.path)
      }
    })
    return map
  }, [effectiveCatalog])

  /** 宿主内置入口（MenuSearch 用）：这些不在 `/plugins/menus` 的下发里，需单独喂给它 */
  const builtinMenus = useMemo<MenuItem[]>(() => {
    const settings: MenuItem[] = isAdmin ? [
      { key: '/settings/config', path: '/settings/config', title: '基础配置', icon: 'SettingOutlined' },
      { key: '/settings/login', path: '/settings/login', title: '登录方式', icon: 'TeamOutlined' },
      { key: '/settings/plugins', path: '/settings/plugins', title: '插件管理', icon: 'AppstoreOutlined' },
      { key: '/settings/layout', path: '/settings/layout', title: '布局设计', icon: 'LayoutOutlined' },
      { key: '/settings/system', path: '/settings/system', title: '系统状态', icon: 'DashboardOutlined' },
      { key: '/settings/topology', path: '/settings/topology', title: '知识拓扑', icon: 'ApartmentOutlined' },
      { key: '/settings/apis', path: '/settings/apis', title: '接口清单', icon: 'ApiOutlined' },
    ] : []
    // 「项目资产」里**不由插件下发菜单**的页（供 ⌘K 搜到）；插件没提供该路由则不列
    const assets: MenuItem[] = ([
      { key: 'board', path: '/board', title: '项目看板', icon: 'ProjectOutlined' },
      { key: 'meetings', path: '/meetings', title: '项目会议', icon: 'TeamOutlined' },
      { key: 'agenda', path: '/agenda', title: '项目日程', icon: 'CalendarOutlined' },
      { key: 'knowledge', path: '/knowledge', title: '项目知识', icon: 'ReadOutlined' },
      { key: 'worklogs', path: '/worklogs', title: '工作汇报', icon: 'ScheduleOutlined' },
      { key: 'diagnosis', path: '/diagnosis', title: '问题分析', icon: 'AimOutlined' },
    ] as MenuItem[]).filter((item) => routePaths.has(item.path as string))
    return [
      { key: '/', path: '/', title: '平台概览', icon: 'DashboardOutlined' },
      { key: '/projects', path: '/projects', title: '项目设置', icon: 'ProjectOutlined' },
      { key: 'pm', path: '/pm', title: '项目管理', icon: 'ProjectOutlined' },
      { key: 'settings', path: '/settings/config', title: '系统设置', icon: 'SettingOutlined', children: settings },
      ...assets,
    ]
  }, [isAdmin, routePaths])

  /** 当前选中的**叶子 key**：路径前缀最长匹配者（/cases/1 也高亮 /cases） */
  const selectedKey = useMemo(() => {
    let best: string | null = null
    let bestLength = -1
    const walk = (items: ResolvedItem[]) => items.forEach((item) => {
      const path = item.path ?? pathByKey.get(item.key)
      if (path && location.pathname.startsWith(path) && path.length > bestLength) {
        bestLength = path.length
        best = item.key
      }
      if (item.children) {
        walk(item.children)
      }
    })
    layout.sider.groups.forEach((group) => walk(group.items))
    return best
  }, [layout, pathByKey, location.pathname])

  /** 顶栏条目 → antd 菜单项（类型节点点它切工作空间第三维并落到首个页面） */
  const topItems = useMemo<MenuProps['items']>(() => {
    return layout.top
      .filter((item) => !item.builtin)
      .map((item) => ({
        key: item.key,
        label: item.label,
        icon: item.icon ? MENU_ICONS[item.icon] : undefined,
      }))
  }, [layout])

  /** 左侧栏条目 → antd 菜单项（树形：类型节点挂子项） */
  const leftNodes = useMemo<MenuProps['items']>(() => {
    const toMenuItem = (item: ResolvedItem): NonNullable<MenuProps['items']>[number] => ({
      key: item.key,
      label: item.label,
      icon: item.icon ? MENU_ICONS[item.icon] : undefined,
      children: item.children && item.children.length > 0 ? item.children.map(toMenuItem) : undefined,
    })
    const groups: MenuProps['items'] = layout.sider.groups.map((group: ResolvedGroup) => ({
      type: 'group' as const,
      label: group.title,
      children: group.items.map(toMenuItem),
    }))
    return groups
  }, [layout])

  /** 顶部点击：类型节点 → 切工作空间第三维（`setWorkType`）并落到该类型的首个页面；
   *  页面项（S-141 的性能子页）→ 直接跳转 */
  const onTopClick = useCallback(({ key }: { key: string }) => {
    const item = layout.top.find((entry) => entry.key === key)
    if (!item) {
      return
    }
    const type = item.type ?? (item.key.startsWith('type:') ? item.key.slice('type:'.length) : undefined)
    if (type && type !== workType) {
      setWorkType(type)
    }
    const target = item.path ?? pathByKey.get(item.key)
    if (target) {
      navigate(target)
    }
  }, [layout, pathByKey, navigate, setWorkType, workType])

  /** 左栏点击：类型节点（或类型树下的子项）= 切类型；菜单项 = 跳到目标路径 */
  const onLeftClick = useCallback(({ key }: { key: string }) => {
    const groups = layout.sider.groups.flatMap((group) => group.items)
    const item = findItem(groups, key)
    if (!item) {
      return
    }
    if (item.type) {
      if (item.type !== workType) {
        setWorkType(item.type)
      }
      // 类型节点本身没有落点；类型树下的子项有落点（它是该类型的具体页面）→ 继续跳
      if (!item.children || item.children.length === 0) {
        const target = item.path ?? pathByKey.get(item.key)
        if (target) {
          navigate(target)
        }
      }
      return
    }
    navigate(pathByKey.get(key) ?? item.path ?? key)
  }, [layout, pathByKey, navigate, setWorkType, workType])

  /**
   * 顶部高亮：**页面项**按**路径最长前缀**（`/perf/plans` 命中「测试编排」而不是「脚本设计」）；
   * 没有页面项命中时，回落到**类型节点**按当前工作类型。
   */
  const activeTop = useMemo(() => {
    const pageHit = layout.top
      .map((item) => ({ key: item.key, isType: Boolean(item.type) || item.key.startsWith('type:'), path: item.path ?? pathByKey.get(item.key) }))
      .filter((entry) => !entry.isType && entry.path
        && (location.pathname === entry.path || location.pathname.startsWith(`${entry.path}/`)))
      .sort((a, b) => (b.path ?? '').length - (a.path ?? '').length)[0]
    if (pageHit) {
      return [pageHit.key]
    }
    if (!workType) {
      return []
    }
    const hit = layout.top.find((item) => (item.type ?? (item.key.startsWith('type:') ? item.key.slice('type:'.length) : undefined)) === workType)
    return hit ? [hit.key] : []
  }, [layout, workType, pathByKey, location.pathname])

  return (
    // 整壳**锁定视口高度**、内部各自滚动：展开左侧子菜单时，左侧栏内容变高只让它自己滚动，
    // 不会把整页顶高、不会让浏览器出现/消失纵向滚动条——否则宽度一缩一放，整页会左右抖一下。
    <Layout className={densityClass} style={{ height: '100vh', overflow: 'hidden' }}>
      <style>{DENSITY_CSS}</style>
      <Header
        style={{
          // **用 antd 令牌而不是写死颜色**（S-232 P2）：暗色模式下写死的 '#fff' 会让顶栏
          // 在夜里仍然是一条白条。令牌随主题（明暗 / 主色）自动变。
          background: token.colorBgContainer,
          display: 'flex',
          alignItems: 'center',
          gap: 12,
          // 顶栏收窄（S-136）：antd Header 默认 64px，这里压到 48——lineHeight 也要归位，
          // 否则 Header 默认的 64px 行高会把子元素撑回高个。
          height: 48,
          lineHeight: 'normal',
          paddingInline: 12,
          borderBottom: `1px solid ${token.colorBorderSecondary}`,
        }}
      >
        {/* 品牌：点击回首页（首页不再单列菜单）——放顶栏还是左栏由方案 theme.brandInHeader 定 */}
        {layout.brandInHeader && brandNode}
        {/* 顶部业务导航（放不下的自动收进 `…`，不换行、不撑高顶栏） */}
        {topItems && topItems.length > 0 && (
          <Menu
            mode="horizontal"
            items={topItems}
            selectedKeys={activeTop}
            onClick={onTopClick}
            style={{ flex: 1, minWidth: 0, borderBottom: 'none' }}
          />
        )}
        {/* 右侧工具组**恒右对齐**（S-136）：靠 marginLeft:auto——中段无菜单时也贴右边。
            顺序：工作空间切换器（折叠·悬停展开） · 工具区 · 搜菜单 · 用户（头像最右）。 */}
        <Space size={6} style={{ marginLeft: 'auto', flexShrink: 0 }}>
          <WorkspaceSwitcher variant={layout.workspaceSwitcher === 'inline' ? 'inline' : 'compact'} />
          <HeaderTools />
          {layout.command && (
            <Tooltip title="搜菜单（⌘K / Ctrl+K）">
              <Button
                size="small"
                type="text"
                icon={<SearchOutlined />}
                onClick={() => setMenuSearchOpen(true)}
                aria-label="搜索菜单"
              />
            </Tooltip>
          )}
          <UserMenu />
        </Space>
        {/* 全局菜单搜索（⌘K / Ctrl+K）：数据直接吃后端下发的菜单清单，不另建索引 */}
        <MenuSearch
          menus={contributed}
          builtinMenus={builtinMenus}
          open={menuSearchOpen}
          onOpenChange={setMenuSearchOpen}
        />
      </Header>
      <Layout style={{ minHeight: 0 }}>
        {leftNodes && leftNodes.length > 0 && (
          <Sider
            // **跟随主题明暗**（S-232 P2）：此前写死 "light" ⇒ 暗色模式下左栏仍是一条白栏。
            // antd 的 Sider 在 dark 下用深色底 + 浅色字，与整体一致。
            theme={dark ? 'dark' : 'light'}
            width={layout.sider.width}
            collapsed={collapsed && !peek}
            collapsedWidth={56}
            trigger={null}
            // 折叠态悬停临时展开（方案 interactions.hoverPeek）：鼠标进左栏展开、移出复原
            onMouseEnter={() => { if (layout.hoverPeek && collapsed) setPeek(true) }}
            onMouseLeave={() => setPeek(false)}
            // 左侧栏自己滚动（菜单长了也不撑高页面，见上面的注释）
            style={{ overflowY: 'auto', overflowX: 'hidden', display: 'flex', flexDirection: 'column' }}
          >
            {/* 品牌放左栏档（theme.brandInHeader=false）：顶栏不再占位，品牌在这顶上 */}
            {!layout.brandInHeader && (
              <div style={{ padding: collapsed && !peek ? '12px 0' : '12px 16px 6px', display: 'flex', justifyContent: collapsed && !peek ? 'center' : 'flex-start' }}>
                {brandNode}
              </div>
            )}
            {/* 左侧：按布局方案编排的分组（跨类型 / 项目资产 / 测试支撑 / 类型树…）。
                折叠/展开用**底部一个干净的把手**（不用 antd 默认的悬浮磁贴触发器）：
                展开态「‹  收起」、折叠态一个图标按钮，与菜单同一底色、无边框不突兀；状态本机记住 */}
            <Menu
              mode="inline"
              inlineCollapsed={collapsed && !peek}
              items={leftNodes}
              selectedKeys={selectedKey ? [selectedKey] : []}
              onClick={onLeftClick}
              style={{ borderInlineEnd: 'none', flex: 1 }}
            />
            {layout.sider.collapsible && (
              <div
                onClick={() => onCollapse(!collapsed)}
                title={collapsed ? '展开侧栏' : '收起侧栏'}
                style={{
                  flex: 'none', display: 'flex', alignItems: 'center', justifyContent: collapsed ? 'center' : 'flex-start',
                  gap: 8, padding: collapsed ? '10px 0' : '10px 20px', cursor: 'pointer',
                  borderTop: '1px solid #f0f0f0', color: '#595959', fontSize: 13,
                  background: 'transparent', userSelect: 'none',
                }}
              >
                {collapsed
                  ? <MenuUnfoldOutlined style={{ fontSize: 15 }} />
                  : <><MenuFoldOutlined style={{ fontSize: 15 }} /><span>收起侧栏</span></>}
              </div>
            )}
          </Sider>
        )}
        {/* flex 列：让**需要填满内容区**的页（如挡板脚本 IDE）用 `flex:1` 精确贴合，
            不必再猜「外壳多高」（曾用 calc(100vh-170px) 硬编码，猜歪就留白/被裁）。
            普通页是单个块级子项，flex 列下行为与原先一致。 */}
        <Content style={{ margin: 16, minWidth: 0, overflow: 'auto', display: 'flex', flexDirection: 'column' }}>
          {/* IDE 式标签页（方案 tabs.enabled；默认关闭）：已打开页面一排，可切换 / 关闭 */}
          {layout.tabs && openTabs.length > 0 && (
            <Tabs
              size="small"
              type="editable-card"
              hideAdd
              activeKey={location.pathname}
              onChange={(key) => navigate(key)}
              onEdit={(key, action) => {
                if (action === 'remove') {
                  setOpenTabs((prev) => prev.filter((item) => item !== key))
                  if (location.pathname === key) {
                    navigate('/')
                  }
                }
              }}
              items={openTabs.map((path) => ({ key: path, label: tabLabelOf(path) }))}
              style={{ marginBottom: 8 }}
            />
          )}
          <Outlet />
        </Content>
      </Layout>
    </Layout>
  )
}

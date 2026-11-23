import { BrowserRouter, Route, Routes } from 'react-router-dom'
import { App as AntdApp, Result, Spin } from 'antd'
import type { ReactNode } from 'react'
import { AuthProvider, useAuth } from './auth/AuthContext'
import AppLayout from './layout/AppLayout'
import ApiList from './pages/ApiList'
import ComposedPage from './pages/ComposedPage'
import Dashboard from './pages/Dashboard'
import LayoutDesigner from './pages/LayoutDesigner'
import Login from './pages/Login'
import LoginProviders from './pages/LoginProviders'
import PluginManage from './pages/PluginManage'
import ProjectWorkspace from './pages/ProjectWorkspace'
import Projects from './pages/Projects'
import SsoCallback from './pages/SsoCallback'
import SystemConfig from './pages/SystemConfig'
import MenuConfigSettings from './pages/MenuConfigSettings'
import HintTextsSettings from './pages/HintTextsSettings'
import SystemStatus from './pages/SystemStatus'
import SystemScheduler from './pages/SystemScheduler'
import Topology from './pages/Topology'
import { PluginErrorBoundary } from './plugin/PluginErrorBoundary'
import { PluginPage } from './plugin/PluginPage'
import { PluginShellProvider, usePluginShell } from './plugin/PluginShellContext'
import { ProjectProvider } from './project/ProjectContext'
import { LocaleProvider } from './locale/LocaleContext'
import { TextOverrideProvider } from './locale/TextOverrideProvider'
import { ThemeProvider } from './theme/ThemeProvider'

/**
 * 宿主根组件：登录态判定 → 拉插件前端清单 → 装配路由。
 *
 * <p>路由 = 宿主**内置路由**（首页、个人中心、系统设置）+ **插件在清单里自定的路由**。
 * 插件页面的路径、标题与所需权限点全部来自插件包，宿主不含任何插件业务知识。</p>
 *
 * <p><b>没有插件时同样有页面</b>：内置路由不依赖插件清单，因此即便一个插件都没启用，
 * 平台仍有完整的首页与个人中心可访问。</p>
 */
export default function App() {
  return (
    <BrowserRouter>
      <AuthProvider>
        {/* 语言（S-87 P1）：**在 ThemeProvider 之外**——antd locale 由 ThemeProvider 的
            ConfigProvider 消费（useLocale），故 LocaleProvider 必须在其上层。
            也在 AuthProvider 之内：用户级覆盖按用户 id 隔离。 */}
        <LocaleProvider>
          {/* 提示文本覆盖层（S-129，22 册 §三）：登录拉覆盖包 + 路由切换 revalidate + 注入当前语言。
              在 LocaleProvider 之内（读语言）；主题/插件壳不感知它。 */}
          <TextOverrideProvider>
          {/* 主题（S-232 P2）：必须在 AuthProvider 之内——它要读当前用户。
              ConfigProvider 包住整棵子树，明暗与主色对全站生效。 */}
          <ThemeProvider>
            <AntdApp>
            <ProjectProvider>
              <PluginShellProvider>
                <ShellRoutes />
              </PluginShellProvider>
            </ProjectProvider>
          </AntdApp>
          </ThemeProvider>
          </TextOverrideProvider>
        </LocaleProvider>
      </AuthProvider>
    </BrowserRouter>
  )
}

function ShellRoutes() {
  const { ready, user } = useAuth()
  const { frontends } = usePluginShell()

  if (!ready) {
    return <Spin fullscreen description="正在初始化…" />
  }

  // 插件声明的**匿名路由**（清单 `"anonymous": true`，如文档分享链接）：挂在登录墙之外，登录与否都能看
  const publicRoutes = frontends.flatMap((plugin) =>
    plugin.routes.filter((route) => route.anonymous).map((route) => (
      <Route
        key={`${plugin.id}:${route.key}`}
        path={route.path.replace(/^\//, '')}
        element={
          <PluginErrorBoundary label={plugin.name}>
            <PluginPage plugin={plugin} route={route} />
          </PluginErrorBoundary>
        }
      />
    )),
  )

  if (!user) {
    return (
      <Routes>
        {publicRoutes}
        {/* SSO 回跳（还没登录——这正是它要做的第一件事） */}
        <Route path="auth/sso/callback" element={<SsoCallback />} />
        <Route path="*" element={<Login />} />
      </Routes>
    )
  }

  return (
    <Routes>
      {publicRoutes}
      {/* SSO 回跳：令牌落库后 user 变非空、会切到本分支，所以这一分支也要挂一份 */}
      <Route path="auth/sso/callback" element={<SsoCallback />} />
      <Route element={<AppLayout />}>
        <Route index element={<Dashboard />} />
        {/* 项目（工作空间）：所有登录用户可用——管理被测系统与项目、进入项目 */}
        <Route path="projects" element={<Projects />} />
        {/* 项目管理：页签容器（看板 / 日历 / 测试计划 等）——页面由插件提供，宿主只画页签 */}
        <Route path="pm" element={<ProjectWorkspace />} />
        {/* 宿主自带的管理页：零插件时也能用（插件管理不能由插件提供，否则自锁） */}
        <Route path="settings/config" element={<AdminOnly><SystemConfig /></AdminOnly>} />
        <Route path="settings/login" element={<AdminOnly><LoginProviders /></AdminOnly>} />
        <Route path="settings/menu-config" element={<AdminOnly><MenuConfigSettings /></AdminOnly>} />
        {/* S-129：提示文本可配置（22 册 §三）——管理员逐键覆盖界面提示语 */}
        <Route path="settings/text-overrides" element={<AdminOnly><HintTextsSettings /></AdminOnly>} />
        <Route path="settings/plugins" element={<AdminOnly><PluginManage /></AdminOnly>} />
        {/* 布局设计器（S-58）：布局＝可配置数据——自己设计布局并存成方案 */}
        <Route path="settings/layout" element={<AdminOnly><LayoutDesigner /></AdminOnly>} />
        <Route path="settings/system" element={<AdminOnly><SystemStatus /></AdminOnly>} />
        {/* S-302：定时任务管理台——消费内核 SchedulerRoutes（清单/立即全跑/cron 试算） */}
        <Route path="settings/scheduler" element={<AdminOnly><SystemScheduler /></AdminOnly>} />
        {/* 平台自述页：知识拓扑与接口清单，均由后端实时数据生成 */}
        <Route path="settings/topology" element={<AdminOnly><Topology /></AdminOnly>} />
        <Route path="settings/apis" element={<AdminOnly><ApiList /></AdminOnly>} />
        {/* 页面组装示例（S-232 P4）：证明「配置 → 版面 → 块」这条链真的通。
            平台级页（不按项目隔离）。 */}
        <Route path="composed" element={<ComposedPage />} />
        {frontends.flatMap((plugin) =>
          plugin.routes.filter((route) => !route.anonymous).map((route) => (
            <Route
              key={`${plugin.id}:${route.key}`}
              // 清单里的路径带前导斜杠，挂到布局路由下需要去掉
              path={route.path.replace(/^\//, '')}
              element={
                <PluginErrorBoundary label={plugin.name}>
                  <PluginPage plugin={plugin} route={route} />
                </PluginErrorBoundary>
              }
            />
          )),
        )}
        <Route
          path="*"
          element={<Result status="404" title="页面不存在" subTitle="可能对应插件未启用，或路径已调整" />}
        />
      </Route>
    </Routes>
  )
}

/** 仅平台管理员可见的页面（后端也会再拦一次，这里只管体验） */
function AdminOnly({ children }: { children: ReactNode }) {
  const { isAdmin } = useAuth()
  if (!isAdmin) {
    return <Result status="403" title="无权限" subTitle="该页面仅平台管理员可访问" />
  }
  return <>{children}</>
}

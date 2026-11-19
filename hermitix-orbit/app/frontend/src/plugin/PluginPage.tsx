import { Suspense, useEffect, useMemo, useState } from 'react'
import { useNavigate, useParams } from 'react-router-dom'
import { Result, Spin, Typography } from 'antd'
import { http } from '../api/http'
import { useAuth } from '../auth/AuthContext'
import { useProject } from '../project/ProjectContext'
import { usePluginShell } from './PluginShellContext'
import type { PluginFrontend, PluginRoute } from '../api/types'
import type { PluginPageComponent, PluginPageProps } from '@hermitix-orbit/plugin-ui'
import { isPlatformUrl } from '../api/scope'
import { resolvePluginPage } from './registry'

/**
 * 插件页面容器：把路由对应的**已注册组件**取出来渲染，并把宿主的能力注入为 props。
 *
 * <p>业务插件的数据按「项目 × 工作类型」隔离，因此注入的 `http` 会把业务接口前缀到当前工作空间；
 * 未选项目时给出明确引导（而不是让页面自己去撞 404）。</p>
 *
 * <p><b>「哪些接口不补前缀」由运行时路由表说了算</b>（S-230）——
 * 此前是一份**手写**的白名单，与插件清单里已声明的作用域**是两份真源**，
 * 漏登记就出 bug（选工作空间后制品库页报错）。判据见 {@link ../api/scope}。</p>
 */
export function PluginPage({ plugin, route }: { plugin: PluginFrontend; route: PluginRoute }) {
  const { hasPermission, user, isAdmin } = useAuth()
  const { current, workType } = useProject()
  const { platformPaths, routesLoaded } = usePluginShell()
  const navigate = useNavigate()
  const params = useParams()

  // S-232 P1 / T-18 P1：页面解析改**异步**（按清单动态加载插件 pages chunk）。
  // resolved 语义：undefined = 加载中；'missing' = 清单里没有该 key；{ error } = chunk 加载失败
  // （S-258 联合定性：吞掉拒绝会「永远转圈」——e2e 里就是「点了没反应直到超时」，必须显性化）；否则为组件。
  const [resolved, setResolved] = useState<PluginPageComponent | null | 'missing' | { error: string } | undefined>(undefined)
  useEffect(() => {
    let alive = true
    setResolved(undefined)
    resolvePluginPage(route.key)
      .then((page) => {
        if (alive) {
          setResolved(page ?? 'missing')
        }
      })
      .catch((cause: unknown) => {
        if (alive) {
          setResolved({ error: cause instanceof Error ? cause.message : String(cause) })
        }
      })
    return () => {
      alive = false
    }
  }, [route.key])

  const projectHttp = useMemo<PluginPageProps['http']>(() => {
    // 匿名路由（如文档分享链接）：没有工作空间上下文，按原路径直连，不做前缀
    if (route.anonymous) {
      return {
        get: <T,>(url: string, query?: Record<string, unknown>) => http.get<T>(url, query),
        post: <T,>(url: string, body?: unknown) => http.post<T>(url, body),
        put: <T,>(url: string, body?: unknown) => http.put<T>(url, body),
        patch: <T,>(url: string, body?: unknown) => http.patch<T>(url, body),
        del: <T,>(url: string) => http.del<T>(url),
        upload: <T,>(url: string, file: File, fields?: Record<string, string>) =>
          http.upload<T>(url, file, fields),
        downloadRaw: (url: string) => http.downloadRaw(url),
        stream: (url, handlers) => http.stream(url, handlers),
      }
    }
    const slug = current?.slug
    const type = workType ?? 'functional'
    // S-257 真修：路由表未就绪（routesLoaded=false）⇒ 回落「不补前缀」（scope.ts 兜底口径）——
    // 宁可打平台级路径 404 一目了然，也不误补项目级路径把平台接口打成静默 404 空表。
    // 续代补防御：已是项目级形状的 URL 不重复补（防双重前缀）。
    const scope = (url: string) =>
      !slug || !url.startsWith('/api/v1/') || url.startsWith('/api/v1/projects/') || !routesLoaded || isPlatformUrl(url, platformPaths)
        ? url
        : `/api/v1/projects/${slug}/${type}${url.slice('/api/v1'.length)}`
    return {
      get: <T,>(url: string, query?: Record<string, unknown>) => http.get<T>(scope(url), query),
      post: <T,>(url: string, body?: unknown) => http.post<T>(scope(url), body),
      put: <T,>(url: string, body?: unknown) => http.put<T>(scope(url), body),
      patch: <T,>(url: string, body?: unknown) => http.patch<T>(scope(url), body),
      del: <T,>(url: string) => http.del<T>(scope(url)),
      upload: <T,>(url: string, file: File, fields?: Record<string, string>) =>
        http.upload<T>(scope(url), file, fields),
      downloadRaw: (url: string) => http.downloadRaw(scope(url)),
      stream: (url, handlers) => http.stream(scope(url), handlers),
    }
  }, [current, workType, route.anonymous, platformPaths, routesLoaded])

  if (!route.anonymous && route.permission && !hasPermission(route.permission)) {
    return <Result status="403" title="无权限" subTitle={`缺少权限点：${route.permission}`} />
  }

  // S-257 真修：路由表未就绪不让页面渲染——scope 判据不完整时发请求会误加项目前缀（平台接口静默 404）。
  // 匿名路由（分享链接）不做前缀，无此依赖，不门控。
  if (!route.anonymous && !routesLoaded) {
    return <Spin description="正在加载接口路由表…" style={{ display: 'block', marginTop: 80 }} />
  }

  // 平台级页面（用户 / 角色 / 审计 / 运维中心）不依赖工作空间，不要求先选项目
  if (!route.anonymous && !route.platform && !current) {
    return (
      <Result
        status="info"
        title="请先选择一个项目"
        subTitle="业务数据按「项目 × 工作类型」隔离：请在页头选择被测系统与项目，或到「项目」页新建。"
      />
    )
  }

  if (resolved === undefined) {
    return <Spin description="正在加载插件页面…" style={{ display: 'block', marginTop: 80 }} />
  }
  if (resolved !== null && typeof resolved === 'object' && 'error' in resolved) {
    return (
      <Result
        status="warning"
        title="插件页面加载失败"
        subTitle={
          <Typography.Text type="secondary">
            路由「{route.key}」的页面 chunk 动态加载失败：{resolved.error}（刷新重试；持续出现请查该插件
            chunk 是否 404 或模块求值报错——S-258 联合定性）
          </Typography.Text>
        }
      />
    )
  }
  if (resolved === 'missing' || resolved === null) {
    return (
      <Result
        status="warning"
        title="页面未随本次构建打包"
        subTitle={
          <Typography.Text type="secondary">
            路由「{route.title ?? route.path}」（{route.key}）由插件「{plugin.name}」声明，
            但其前端源码不在本次构建的 plugins-src 目录中。
          </Typography.Text>
        }
      />
    )
  }

  const Page = resolved

  const props: PluginPageProps = {
    http: projectHttp, hasPermission, navigate, params,
    // 当前用户：列表页列设置等按用户隔离的能力要用（见 shared 的 DataTable）
    user: user ? { userId: user.userId, username: user.username } : undefined,
    // 当前工作类型：页面按类型取平台级字典（如缺陷类型）时用
    workType: workType ?? undefined,
    // 是否平台管理员：页面内的「分类选项」等写平台配置（`sys_config`）的能力据此显隐
    isAdmin,
  }
  return (
    <Suspense fallback={<Spin description="正在加载插件页面…" style={{ display: 'block', marginTop: 80 }} />}>
      <Page {...props} />
    </Suspense>
  )
}

import { createContext, useContext, useEffect, useMemo, useState, type ReactNode } from 'react'
import { http } from '../api/http'
import { useAuth } from '../auth/AuthContext'
import type { PluginFrontend } from '../api/types'
import { platformPathTemplates, type ApiRoute } from '../api/scope'

/**
 * 插件前端清单上下文。
 *
 * <p>宿主里不止一处要这份清单：路由装配（{@link ../App}）与首页的功能模块入口（Dashboard）。
 * 集中到一处拉取，避免重复请求。</p>
 *
 * <p>清单为空（未启用任何插件，或插件都不带前端）是**正常状态**，不是错误——
 * 宿主的内置页面（首页、个人中心等）不依赖它，所以一个插件都没有时平台依然完整可用。</p>
 *
 * <p><b>顺带拉接口路由表</b>（S-230）：插件页面判定「这个接口要不要补项目前缀」，
 * 判据是**运行时路由表**（内核 + 插件接口的并集）——此前是一份手写白名单，
 * 漏登记就出 bug（选工作空间后制品库页报错）。与 `frontends` **同一个请求周期**拉，
 * 不额外多一次往返。</p>
 */
interface PluginShellValue {
  /** 已启用插件的前端贡献；无插件时为空数组 */
  frontends: PluginFrontend[]
  /** 清单是否已加载完成（成功或失败）；完成前为 false */
  loaded: boolean
  /** 接口路由表是否已加载完成（成功或失败）；完成前为 false（S-257 真修：scope 判据未就绪不让插件页面渲染） */
  routesLoaded: boolean
  /**
   * **平台级接口路径模板**（S-230）：据此判定某接口该不该补项目前缀。
   *
   * <p>拉不到路由表时为空数组 ⇒ 宿主**一律不补前缀**（见 {@link ../api/scope} 的兜底口径）。</p>
   */
  platformPaths: string[]
}

const PluginShellContext = createContext<PluginShellValue | null>(null)

export function PluginShellProvider({ children }: { children: ReactNode }) {
  const { user } = useAuth()
  const [frontends, setFrontends] = useState<PluginFrontend[]>([])
  const [platformPaths, setPlatformPaths] = useState<string[]>([])
  const [loaded, setLoaded] = useState(false)
  const [routesLoaded, setRoutesLoaded] = useState(false)

  useEffect(() => {
    if (!user) {
      setFrontends([])
      setPlatformPaths([])
      setLoaded(true)
      setRoutesLoaded(true)
      return
    }
    let alive = true
    setLoaded(false)
    // S-257 续代补缺：登录后 effect 重跑必须把 routesLoaded 也拉回 false——
    // 否则旗标残留登出态的 true，首次登录后的路由表拉取窗口期门控敞开，
    // scope 拿着空 platformPaths 误加项目前缀（S-244 终验 404×2 的根因）。
    setRoutesLoaded(false)
    http
      .get<PluginFrontend[]>('/api/v1/plugins/frontends')
      .then((items) => {
        if (alive) {
          setFrontends(items)
        }
      })
      .catch(() => {
        // 拉不到清单不阻塞宿主：内置页面照常，功能模块区退化为空态
        if (alive) {
          setFrontends([])
        }
      })
      .finally(() => {
        if (alive) {
          setLoaded(true)
        }
      })
    // 接口路由表（作用域判据）：与前端清单**并行**拉，不互相阻塞——
    // 清单失败不影响路由表，路由表失败不影响清单。
    http
      .get<ApiRoute[]>('/api/v1/system/apis')
      .then((routes) => {
        if (alive) {
          setPlatformPaths(platformPathTemplates(routes ?? []))
        }
      })
      .catch(() => {
        // 拉不到路由表 ⇒ 平台级路径集合为空 ⇒ 一律不补前缀（见 api/scope 的兜底口径）。
        // 不静默：打一条告警，否则「作用域判定退化成不补前缀」这件事没人知道。
        if (alive) {
          setPlatformPaths([])
          console.warn('[hermitix-orbit] 接口路由表拉取失败，插件接口将一律按平台级调用（不补项目前缀）')
        }
      })
      .finally(() => {
        // S-257 真修：路由表请求**settle 即置位**（成功或失败）——插件页面据此门控渲染，
        // 不在 scope 判据未就绪的窗口期发请求（那正是「平台接口被误加项目前缀 → 静默 404」的竞态）。
        if (alive) {
          setRoutesLoaded(true)
        }
      })
    return () => {
      alive = false
    }
  }, [user])

  const value = useMemo<PluginShellValue>(
    () => ({ frontends, loaded, routesLoaded, platformPaths }),
    [frontends, loaded, routesLoaded, platformPaths],
  )
  return <PluginShellContext.Provider value={value}>{children}</PluginShellContext.Provider>
}

/** 取插件前端清单；必须在 PluginShellProvider 内使用 */
export function usePluginShell(): PluginShellValue {
  const value = useContext(PluginShellContext)
  if (!value) {
    throw new Error('usePluginShell 必须在 PluginShellProvider 内使用')
  }
  return value
}

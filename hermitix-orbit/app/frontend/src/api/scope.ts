/**
 * **接口作用域判定**：这个接口要不要补「项目 × 工作类型」前缀？（S-230）
 *
 * <p><b>为什么不再手写白名单</b>：此前宿主里有一份手写的 `PLATFORM_PREFIXES`（24 条），
 * 而**插件清单里已经声明了每条接口的路径、且路径自带作用域**
 * （项目级 `/api/v1/projects/{slug}/{type}/…` vs 平台级 `/api/v1/artifacts`）。
 * 那是**两份真源**，漏一条就出 bug——本项就是这么坏的：
 * 选了工作空间后，宿主把 `/api/v1/artifacts` 补成项目级路径 → 404 → **制品库页报错**。
 * 同形坑 S-192 已踩过一次（`/api/v1/perf-engines`），那次**只补了白名单、没改机制**，
 * 于是同一个坑又踩了一次，且这次**同时坏了 4 条路径**。</p>
 *
 * <p><b>判据＝运行时路由表</b>（`GET /api/v1/system/apis` 的 `Router.describe()`）：
 * 它是**内核接口 + 插件接口的并集**，且带 `source` 字段能区分来源。
 * 为什么不用「只从插件清单推导」：<b>内核接口不在任何插件清单里</b>，
 * 而插件页面确实要调内核接口（如 `/api/v1/system/config` 被三个插件调用）——
 * 只从插件清单推导会**修好制品库、弄坏配置读取**。</p>
 *
 * <p><b>为什么用运行时而不是编译期</b>：插件可热加载、可停用，静态推导会与运行态漂移。
 * 运行时路由表**永远与实际能路由的接口一致**。</p>
 *
 * <p><b>兜底</b>：路由表拉不到时回落「<b>不补前缀</b>」——
 * 宁可不补（打平台级路径，404 一目了然），也不补（打项目级路径，404 且看不出原因）。
 * 并<b>记一条告警</b>，不静默。</p>
 */

/** 后端路由表的一项（与 `ApiRoute` 同形，`GET /api/v1/system/apis` 的 data 项） */
export interface ApiRoute {
  method: string
  path: string
  permission?: string | null
  anonymous: boolean
  source: string
}

/**
 * 项目级路径的固定段：`/api/v1/projects/{slug}/{workType}`。
 *
 * <p>与后端 `ProjectResolver.PREFIX`（`^/api/v1/projects/([^/]+)(?:/([^/]+))?`）同口径——
 * **只认带工作类型的那一档**：插件的项目级接口一律是「项目 + 工作类型 + 业务路径」三段。</p>
 */
const PROJECT_PREFIX = /^\/api\/v1\/projects\/[^/]+\/[^/]+/

/**
 * 路径模板 → 正则（`{id}` 匹配一段）。
 *
 * <p>用来把路由表里的模板路径（如 `/api/v1/artifacts/{id}/download`）与
 * 前端实际请求的路径（如 `/api/v1/artifacts/42/download`）对上。</p>
 */
function pathMatcher(template: string): RegExp {
  const parts = template.split(/\{[^/}]+\}/)
  const rx = parts.map((part) => part.replace(/[.*+?^${}()|[\]\\]/g, '\\$&')).join('[^/]+')
  return new RegExp(`^${rx}$`)
}

/**
 * 从路由表算出「平台级路径模板」集合。
 *
 * <p><b>判据</b>：路径**不含** `/api/v1/projects/…` ⇒ 平台级。
 * 内核接口（`source == 'kernel'`）一律不含项目前缀 ⇒ 一律平台级。</p>
 */
export function platformPathTemplates(routes: ApiRoute[]): string[] {
  const out = new Set<string>()
  for (const route of routes ?? []) {
    const path = route?.path ?? ''
    if (!path) {
      continue
    }
    if (!PROJECT_PREFIX.test(path)) {
      out.add(path)
    }
  }
  return [...out]
}

/**
 * 判定某个 URL 是不是平台级（**不该**补项目前缀）。
 *
 * <p>匹配顺序：**先精确、再模板**。模板命中即算平台级；
 * 都不命中 ⇒ **不是**平台级（要补前缀）——这是「清单说了算」的自然结果：
 * 路由表里没有的路径，宿主无从知道它的作用域。</p>
 *
 * @param url 前端要调用的 URL（裸路径，不含 query）
 * @param templates 平台级路径模板集合
 */
export function isPlatformUrl(url: string, templates: string[]): boolean {
  if (!url.startsWith('/api/v1/')) {
    return true
  }
  // S-257 续代终修：剥掉查询串再比——pathMatcher 的 $ 锚会被 ?query 打破
  // （/perf/pools 页传 带查询串的 URL → 误判非平台级 → 补前缀 → 404×2）。
  // 去掉末尾斜杠（前端有些调用带 `/`、后端路由不带）——两边都归一后再比
  const bare = (url.length > 1 && url.endsWith('/') ? url.slice(0, -1) : url).split('?')[0]
  for (const template of templates) {
    if (template === bare) {
      return true
    }
  }
  for (const template of templates) {
    if (template.includes('{') && pathMatcher(template).test(bare)) {
      return true
    }
  }
  return false
}

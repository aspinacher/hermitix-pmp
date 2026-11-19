/**
 * **运行时配置**（S-232 P1：前后端分离部署）。
 *
 * <p><b>问题</b>：前端产物独立发布后（nginx / CDN），页面在**另一个源**，
 * 请求要发往后端地址。前端怎么知道那个地址？
 *
 * <p><b>两种做法</b>：
 * - **构建期注入**（{@code VITE_API_BASE}）：简单，但**每个环境要重新构建**——
 *   同一份产物不能发到测试与生产；
 * - **运行时注入**（读 {@code /config.js}）：一份产物可发多个环境。
 *
 * <p><b>选运行时注入</b>（构建期作兜底）：前端静态服务（nginx / CDN）放一个
 * {@code config.js}，内容形如
 * {@code window.__HERMITIX_CONFIG__ = { apiBase: 'http://backend:8080' }}；
 * 页面启动时读它。</p>
 *
 * <p><b>兜底链</b>：{@code /config.js} → 构建期 {@code VITE_API_BASE} → 空（= 同源）。
 * 空 ⇒ 请求打**相对路径** ⇒ 同源部署时正确；分离部署时前端服务需要把 {@code /api} 反代到后端
 * （nginx 的 {@code location /api { proxy_pass ... }}）——<b>这也是一种正当的分离形态</b>
 * （前端不需要知道后端地址，由网关转）。</p>
 */

/** 运行时配置（由 {@code /config.js} 提供）。 */
export interface RuntimeConfig {
  /** 后端 API 基地址（如 {@code http://backend:8080}）；空 = 同源 / 走网关反代 */
  apiBase?: string
}

declare global {
  interface Window {
    __HERMITIX_CONFIG__?: RuntimeConfig
  }
}

let cached: RuntimeConfig | null = null

/**
 * 读运行时配置（**只读一次**，缓存）。
 *
 * <p>读不到（没有 {@code /config.js}、或它加载失败）⇒ 返回空对象 ⇒ 请求走相对路径。</p>
 */
export function runtimeConfig(): RuntimeConfig {
  if (cached) {
    return cached
  }
  const fromWindow = typeof window !== 'undefined' ? window.__HERMITIX_CONFIG__ : undefined
  const fromBuild = (import.meta.env?.VITE_API_BASE as string | undefined) ?? ''
  cached = {
    ...(fromWindow ?? {}),
    // 构建期作兜底：窗口配置里没给才用它
    apiBase: fromWindow?.apiBase || fromBuild,
  }
  return cached
}

/**
 * 把接口路径拼成完整 URL。
 *
 * @param path 接口路径（形如 {@code /api/v1/artifacts}）
 */
export function apiUrl(path: string): string {
  const base = runtimeConfig().apiBase
  if (!base) {
    return path
  }
  return base.replace(/\/+$/, '') + path
}

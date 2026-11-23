import type { Envelope } from '@hermitix-orbit/plugin-ui'
import { apiUrl } from './runtimeConfig'

/**
 * 统一的后端访问器。
 *
 * <p>宿主与插件页面**共用同一个实例**：拼 query、带 `Authorization`、解开后端统一信封、把业务错误码
 * 抛成 {@link ApiError}，并在未认证时通知上层回到登录页。插件页面通过 `PluginPageProps.http` 拿到它，
 * 因此各插件不必重复实现这套逻辑。</p>
 */

/** 访问令牌在 sessionStorage 里的键（AuthProvider 与本模块共用） */
export const TOKEN_KEY = 'hermitix-orbit.token'

let accessToken: string | null = null
let onUnauthorized: (() => void) | null = null

/** 设置当前访问令牌（登录后 / 恢复会话时由 AuthProvider 调用） */
export function setAccessToken(token: string | null): void {
  accessToken = token
}

/** 注册「未认证」回调（由 AuthProvider 注入，用于回登录页） */
export function setUnauthorizedHandler(handler: (() => void) | null): void {
  onUnauthorized = handler
}

/** 业务错误：带后端错误码与 traceId，页面可按码分支处理 */
export class ApiError extends Error {
  constructor(
    readonly code: number,
    message: string,
    readonly traceId?: string,
  ) {
    super(message)
    this.name = 'ApiError'
  }
}

/** 后端错误码（见 `docs/04_接口文档.md` §九） */
export const ErrorCode = {
  PARAM_INVALID: 1001,
  UNAUTHORIZED: 1002,
  FORBIDDEN: 1003,
  NOT_FOUND: 1004,
  CONFLICT: 1005,
  INTERNAL: 1007,
} as const

/** 拼接 query（跳过 undefined / null） */
function buildQuery(params?: Record<string, unknown>): string {
  if (!params) {
    return ''
  }
  const search = new URLSearchParams()
  for (const [key, value] of Object.entries(params)) {
    if (value !== undefined && value !== null) {
      search.append(key, String(value))
    }
  }
  const query = search.toString()
  return query ? `?${query}` : ''
}

/**
 * 解包响应。
 *
 * <p>401（未登录/过期）与 403（已登录但无权限）**必须分开**：把 403 当成会话过期会把用户莫名踢下线
 * ——曾经因此让普通用户的导航直接消失。</p>
 *
 * <p>TID 只认**后端回写的** {@code X-Request-Id}（后端权威生成，见 `TraceContext`）——客户端不再自带
 * TID，故请求没到后端时（网络异常）就没有 TID，此时如实不带，不伪造。</p>
 */
async function unwrap<T>(response: Response): Promise<T> {
  const traceId = response.headers.get('X-Request-Id') ?? undefined
  if (response.status === 401) {
    onUnauthorized?.()
    throw new ApiError(ErrorCode.UNAUTHORIZED, '未认证或登录已过期', traceId)
  }
  if (response.status === 403) {
    throw new ApiError(ErrorCode.FORBIDDEN, '无权限访问该资源', traceId)
  }
  let envelope: Envelope<T>
  try {
    envelope = (await response.json()) as Envelope<T>
  } catch {
    // 不是 JSON（如代理返回了 HTML）——别让 JSON.parse 的原始报错冒出去
    throw new ApiError(ErrorCode.INTERNAL, `服务响应异常（HTTP ${response.status}）`, traceId)
  }
  if (envelope.code !== 0) {
    if (envelope.code === ErrorCode.UNAUTHORIZED) {
      onUnauthorized?.()
    }
    throw new ApiError(envelope.code, envelope.message, envelope.traceId ?? traceId)
  }
  return envelope.data
}

/** 请求头：带令牌。**不带任何追踪头**——TID 由后端生成（见模块注释）。multipart 不设 Content-Type，交给浏览器补 boundary。 */
function headers(json: boolean): Record<string, string> {
  return {
    ...(json ? { 'Content-Type': 'application/json' } : {}),
    ...(accessToken ? { Authorization: `Bearer ${accessToken}` } : {}),
  }
}

async function send<T>(
  method: string,
  url: string,
  body?: unknown,
  params?: Record<string, unknown>,
): Promise<T> {
  let response: Response
  try {
    response = await fetch(apiUrl(url) + buildQuery(params), {
      method,
      headers: headers(true),
      body: body === undefined ? undefined : JSON.stringify(body),
    })
  } catch {
    throw new ApiError(ErrorCode.INTERNAL, '网络异常，请检查连接后重试')
  }
  return unwrap<T>(response)
}

/** 上传文件（multipart）：用于插件包安装等场景 */
async function upload<T>(url: string, file: File, fields?: Record<string, string>): Promise<T> {
  const form = new FormData()
  form.append('file', file)
  for (const [key, value] of Object.entries(fields ?? {})) {
    form.append(key, value)
  }
  let response: Response
  try {
    response = await fetch(apiUrl(url), { method: 'POST', headers: headers(false), body: form })
  } catch {
    throw new ApiError(ErrorCode.INTERNAL, '网络异常，请检查连接后重试')
  }
  return unwrap<T>(response)
}

/**
 * 下载**原始字节**（不进 JSON 信封）。
 *
 * <p>为什么要有这个：后端有些接口回的是 {@code RawBytes}（原始二进制，如制品下载）——
 * {@link http.get} 会去 {@code response.json()}，二进制当场解析失败。
 * 此前有两处**手写 fetch** 绕开 {@code http}（各自读 sessionStorage 拿令牌），
 * 那是**两份独立实现**：前端加可配置后端地址（S-232 P1）时它们会漏改。
 * 故收进这里——**一处**、自动带上后端地址与令牌。</p>
 *
 * @param url 接口路径
 * @returns 字节内容
 */
async function downloadRaw(url: string): Promise<Blob> {
  let response: Response
  try {
    response = await fetch(apiUrl(url), { headers: headers(true) })
  } catch {
    throw new ApiError(ErrorCode.INTERNAL, '网络异常，请检查连接后重试')
  }
  if (!response.ok) {
    // 非 2xx：后端可能回了 JSON 错误信封，尽量读出可读的消息
    let message = `下载失败（HTTP ${response.status}）`
    try {
      const envelope = (await response.json()) as Envelope<unknown>
      if (envelope?.message) {
        message = envelope.message
      }
    } catch {
      /* 不是 JSON（真的是二进制或空）：保留默认消息 */
    }
    throw new ApiError(envelopeCode(response.status), message, response.headers.get('X-Request-Id') ?? undefined)
  }
  return response.blob()
}

/** HTTP 状态码 → 业务错误码（下载失败时给个能显示的码）。 */
function envelopeCode(status: number): number {
  if (status === 401) {
    return ErrorCode.UNAUTHORIZED
  }
  if (status === 403) {
    return ErrorCode.FORBIDDEN
  }
  if (status === 404) {
    return ErrorCode.NOT_FOUND
  }
  return ErrorCode.INTERNAL
}

/** 解析一帧 SSE（`event:` / `data:` 行，空行分帧；`:` 开头是注释/心跳）。 */
function dispatchFrame(chunk: string, onEvent: (event: string, data: unknown) => void): void {
  let event = 'message'
  const dataLines: string[] = []
  for (const line of chunk.split('\n')) {
    if (line.startsWith(':')) {
      continue
    }
    if (line.startsWith('event:')) {
      event = line.slice(6).trim()
    } else if (line.startsWith('data:')) {
      dataLines.push(line.slice(5).replace(/^ /, ''))
    }
  }
  if (dataLines.length === 0) {
    return
  }
  const raw = dataLines.join('\n')
  let data: unknown = raw
  try {
    data = JSON.parse(raw)
  } catch {
    // 非 JSON 就原样给出
  }
  onEvent(event, data)
}

/**
 * **SSE 流**：`EventSource` 不能带请求头，故用 `fetch` + 流式读取，复用同一套 `Authorization`。
 * 返回关闭函数（中止连接，不会触发 `onError`）。
 */
function stream(
  url: string,
  handlers: { onEvent: (event: string, data: unknown) => void; onError?: () => void },
): () => void {
  const controller = new AbortController()
  void (async () => {
    try {
      const response = await fetch(apiUrl(url), { headers: headers(false), signal: controller.signal })
      if (!response.ok || !response.body) {
        handlers.onError?.()
        return
      }
      const reader = response.body.getReader()
      const decoder = new TextDecoder()
      let buffer = ''
      for (;;) {
        const { done, value } = await reader.read()
        if (done) {
          break
        }
        buffer += decoder.decode(value, { stream: true })
        let boundary = buffer.indexOf('\n\n')
        while (boundary >= 0) {
          dispatchFrame(buffer.slice(0, boundary), handlers.onEvent)
          buffer = buffer.slice(boundary + 2)
          boundary = buffer.indexOf('\n\n')
        }
      }
      handlers.onError?.()
    } catch {
      if (!controller.signal.aborted) {
        handlers.onError?.()
      }
    }
  })()
  return () => controller.abort()
}

/**
 * 带**自定义请求头**的 GET：给条件请求（`If-None-Match`）这类场景用。
 *
 * <p>与 {@link send} 的分工：这里**不解包信封、不抛业务错误**，原样交回 `Response`——
 * 304（未变更）这类「非 200 但正常」的状态由调用方自理。后端地址与令牌仍统一从这里拼
 * （不回退到「各处手写 fetch」的老路，见本模块头注）。</p>
 */
async function getRaw(url: string, extraHeaders?: Record<string, string>): Promise<Response> {
  return fetch(apiUrl(url), { method: 'GET', headers: { ...headers(false), ...extraHeaders } })
}
/** 供宿主与插件页面共用的后端访问器 */
export const http = {
  getRaw,
  get: <T>(url: string, params?: Record<string, unknown>) => send<T>('GET', url, undefined, params),
  post: <T>(url: string, body?: unknown) => send<T>('POST', url, body),
  put: <T>(url: string, body?: unknown) => send<T>('PUT', url, body),
  patch: <T>(url: string, body?: unknown) => send<T>('PATCH', url, body),
  del: <T>(url: string) => send<T>('DELETE', url),
  upload,
  downloadRaw,
  stream,
}

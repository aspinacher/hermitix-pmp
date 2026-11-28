import { apiUrl } from '@hermitix-orbit/plugin-ui'
import type { Envelope } from '@hermitix-orbit/plugin-ui'

/**
 * **带 body 的 DELETE**（开放集成域专用）。
 *
 * <p><b>为什么需要这一份</b>：本域冻结的接口契约里，「轮换」与「吊销」是**同一个端点**
 * （{@code DELETE /api/v1/open/api-keys/{id}}），靠 body 里的 {@code {"rotate":true}} 区分：
 * 带 rotate = 签发新键并把旧键置废弃，不带 = 直接吊销。</p>
 *
 * <p>而共享契约包 {@code @hermitix-orbit/plugin-ui} 给插件的 {@code PluginPageProps.http}
 * 只有 {@code del(url)}——<b>没有 body 位</b>（宿主 {@code api/http.ts} 的 {@code send()}
 * 支持 body，但 {@code del()} 没把它透出来）。于是插件侧**无法**用标准客户端发出
 * 「DELETE + body」这个调用。</p>
 *
 * <p><b>为什么不改共享契约</b>：契约包是宿主与**全部**插件的公共面，改它要连带改宿主
 * {@code PluginPage} 的注入逻辑，超出本模块的施工边界。此处按宿主的信封语义就地实现
 * 一份**只服务本域**的等价调用，并复用契约包导出的 {@link apiUrl} 拼后端地址——
 * 这样「后端地址可配置」（S-232 P1）这条约定仍然只有一处实现，不会出现两套拼址逻辑。</p>
 *
 * <p><b>作用域</b>：宿主注入的 http 会按运行时路由表决定要不要补「项目 × 工作类型」前缀；
 * 本域的接口路径是 {@code /api/v1/open/...}（平台级，不含项目段），两种拼法结果一致。
 * 后端对 DELETE 也读请求体（{@code RequestHandler} 按 Content-Type 解析，与方法无关），
 * 故 {@code {"rotate":true}} 能被读到。</p>
 *
 * <p><b>与标准客户端的一处已知差异</b>：标准客户端遇 401 会触发宿主的「登出并回登录页」回调；
 * 本文件拿不到那个回调（未由契约包导出），故 401 只抛出错误码 1002 的异常，
 * 页面照常提示「未认证或登录已过期」。<b>影响面仅此一个调用</b>——其余请求仍走标准客户端。</p>
 */

/**
 * 会话令牌在 sessionStorage 的键——与宿主 {@code api/http.ts} 的 {@code TOKEN_KEY} 同键。
 *
 * <p>宿主登录 / 登出 / 恢复会话时同步维护这一份（{@code AuthContext} 写 sessionStorage，
 * {@code api/http.ts} 写内存副本），故读到的必然是当前登录用户的那枚令牌。</p>
 */
const TOKEN_KEY = 'hermitix-orbit.token'

/** 业务错误码（与宿主 {@code api/http.ts} 的 ErrorCode 同一取值）。 */
const CODE_UNAUTHORIZED = 1002
const CODE_FORBIDDEN = 1003
const CODE_INTERNAL = 1007

/** 与宿主 ApiError 同形的错误：{@code showError} 据此展示消息与 TID（traceId）。 */
export class OpenApiError extends Error {
  constructor(
    readonly code: number,
    message: string,
    readonly traceId?: string,
  ) {
    super(message)
    this.name = 'ApiError'
  }
}

/**
 * 发一个带 JSON body 的 DELETE，并按宿主信封解包。
 *
 * @param url  接口路径（如 {@code /api/v1/open/api-keys/1}）
 * @param body 请求体；缺省为无体（等价于普通吊销）
 * @returns 信封里的 data
 */
export async function deleteWithBody<T>(url: string, body?: unknown): Promise<T> {
  const token = sessionStorage.getItem(TOKEN_KEY)
  let response: Response
  try {
    response = await fetch(apiUrl(url), {
      method: 'DELETE',
      headers: {
        'Content-Type': 'application/json',
        ...(token ? { Authorization: `Bearer ${token}` } : {}),
      },
      body: body === undefined ? undefined : JSON.stringify(body),
    })
  } catch {
    throw new OpenApiError(CODE_INTERNAL, '网络异常，请检查连接后重试')
  }
  const traceId = response.headers.get('X-Request-Id') ?? undefined
  if (response.status === 401) {
    throw new OpenApiError(CODE_UNAUTHORIZED, '未认证或登录已过期', traceId)
  }
  if (response.status === 403) {
    throw new OpenApiError(CODE_FORBIDDEN, '无权限访问该资源', traceId)
  }
  let envelope: Envelope<T>
  try {
    envelope = (await response.json()) as Envelope<T>
  } catch {
    throw new OpenApiError(CODE_INTERNAL, `服务响应异常（HTTP ${response.status}）`, traceId)
  }
  if (envelope.code !== 0) {
    throw new OpenApiError(envelope.code, envelope.message, envelope.traceId ?? traceId)
  }
  return envelope.data
}

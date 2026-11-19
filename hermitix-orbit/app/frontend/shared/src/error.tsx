import { notification, Typography } from 'antd'

/**
 * 统一的错误提示与 **TID（追踪 ID）**。
 *
 * <p>后端每个响应都带 `X-Request-Id` 头，业务失败时还会在信封里回一个 `traceId`。页面只要改用
 * {@link showError} 展示异常，就会顺带把这条 **TID** 显示出来并支持**一键复制**——排查问题时拿它在
 * 服务端日志里检索（日志模板已带 `%X{traceId}`），一次请求的全部日志即被捞出来，直接定位根因。</p>
 *
 * <p>TID **只由后端生成**（客户端不自造）：纯客户端错误（网络异常、渲染崩溃）没有服务端请求，
 * 就没有 TID——此时只显示消息，给出一个查不到的 TID 只会误导。</p>
 */

/**
 * 报错**展示方式**（S-23）：可在「设置 › 基础配置」用 `ui.error.display` 切换——
 * `banner`（顶部细条，自动消失，**默认**：不打断）/ `notification`（右上角卡片，**停留到人主动关闭**，
 * 带一键复制 TID）/ `silent`（不弹，只落控制台）。后端把该键经 `GET /api/v1/system/config` 下发，
 * 外壳启动时读一次（见 AppLayout）。
 */
export type ErrorDisplayMode = 'banner' | 'notification' | 'silent'

/** 默认档：**不打断**（顶部细条）——比「右上角卡片停留到关闭」更轻，但仍看得见。 */
export const DEFAULT_ERROR_DISPLAY: ErrorDisplayMode = 'banner'

/** 白名单归一：值非法（空 / 拼错）回落默认——别让一个写错的配置把报错弄没。 */
export function resolveErrorDisplayMode(raw?: string | null): ErrorDisplayMode {
  const value = (raw ?? '').trim().toLowerCase()
  return value === 'banner' || value === 'notification' || value === 'silent'
    ? value
    : DEFAULT_ERROR_DISPLAY
}

let errorDisplayMode: ErrorDisplayMode = DEFAULT_ERROR_DISPLAY

/** 设置报错展示方式（外壳启动时按 `ui.error.display` 调一次）。 */
export function setErrorDisplayMode(mode: ErrorDisplayMode): void {
  errorDisplayMode = mode
}

/** 取异常的 TID（后端 `traceId`）；没有则返回 undefined。 */
export function traceIdOf(cause: unknown): string | undefined {
  if (cause && typeof cause === 'object' && 'traceId' in cause) {
    const traceId = (cause as { traceId?: unknown }).traceId
    return typeof traceId === 'string' && traceId ? traceId : undefined
  }
  return undefined
}

/** 异常的可读文本。 */
export function errorMessageOf(cause: unknown): string {
  if (cause instanceof Error && cause.message) {
    return cause.message
  }
  if (cause === null || cause === undefined) {
    return '操作失败'
  }
  return String(cause)
}

/** 错误提示内容：消息 + **可复制的 TID**（无 TID 时只显示消息）。 */
export function ErrorContent({ cause }: { cause: unknown }) {
  const text = errorMessageOf(cause)
  const traceId = traceIdOf(cause)
  if (!traceId) {
    return <>{text}</>
  }
  return (
    <div style={{ display: 'flex', flexDirection: 'column', gap: 2 }}>
      <span>{text}</span>
      <Typography.Text
        type="secondary"
        style={{ fontSize: 12 }}
        copyable={{ text: traceId, tooltips: ['复制 TID', '已复制'] }}
      >
        TID {traceId}
      </Typography.Text>
    </div>
  )
}

/**
 * 统一的错误提示：展示后端消息，并附上 **TID**（用于检索日志定位根因）。
 *
 * <p>呈现方式由 {@link ErrorDisplayMode} 决定（S-23）：默认 `banner`（顶部细条，自动消失、不打断）；
 * `notification`（右上角卡片，**停留到人主动关闭**，带一键复制 TID）；`silent`（不弹、只落控制台）。
 * 三种都带 TID——**TID 只由后端生成**，纯客户端错误（无服务端请求）没有 TID，此时只显示消息。</p>
 *
 * <p><b>自动化测试怎么取这条错误</b>：它是 **DOM 节点**，不是 console 日志（http 客户端也不打印日志）
 * ——控制台里取不到（`silent` 档除外）。可靠做法：① 用 {@code MutationObserver} 盯
 * {@code .ant-notification-notice} / {@code #hermitix-orbit-error-banner}；② 直接解析响应体
 * （业务错误是 HTTP **200** + 信封 {@code code≠0}，按 status 抓不到）。</p>
 */
export function showError(cause: unknown): void {
  const text = errorMessageOf(cause)
  const traceId = traceIdOf(cause)

  // 静默：不弹，只落控制台（消息 + TID 仍在，便于排查）
  if (errorDisplayMode === 'silent') {
    console.warn('[hermitix-orbit] 操作失败：', text, traceId ? `TID ${traceId}` : '')
    return
  }

  // 通知中心：右上角卡片，**停留到人主动关闭**（排障时拿 TID 去检索日志）
  if (errorDisplayMode === 'notification') {
    notification.error({
      message: text,
      description: traceId ? (
        <Typography.Text
          type="secondary"
          style={{ fontSize: 12 }}
          copyable={{ text: traceId, tooltips: ['复制 TID', '已复制'] }}
        >
          TID {traceId}
        </Typography.Text>
      ) : undefined,
      // **不自动隐藏**：停留到人主动关闭
      duration: 0,
      // 同一条错误（同 TID / 同文案）不重复堆叠
      key: traceId ?? text,
      placement: 'topRight',
    })
    return
  }

  // 默认：顶部细条，自动消失，不打断
  showBanner(text, traceId)
}

/**
 * 顶部细条（`banner` 档）：不打断、自动消失。**不引 antd 静态 `message`**——它在未用
 * `App.useApp()` 的调用点会告警，且 antd 把 message 的 `closable` 写死为 false。自绘一个固定容器：
 * 点一下即关，6 秒自动散；容器 `pointerEvents:none` 只把点击留给条目本身，不挡页面操作。
 */
const BANNER_HOST_ID = 'hermitix-orbit-error-banner'
function showBanner(text: string, traceId?: string): void {
  let host = document.getElementById(BANNER_HOST_ID)
  if (!host) {
    host = document.createElement('div')
    host.id = BANNER_HOST_ID
    host.style.cssText = 'position:fixed;top:0;left:0;right:0;z-index:1100;display:flex;'
      + 'flex-direction:column;align-items:center;gap:6px;padding:8px 0;pointer-events:none'
    document.body.appendChild(host)
  }
  const item = document.createElement('div')
  item.setAttribute('role', 'alert')
  item.title = '点击关闭'
  item.style.cssText = 'pointer-events:auto;cursor:pointer;max-width:80vw;background:#fff2f0;'
    + 'color:#a8071a;border:1px solid #ffccc7;border-radius:6px;padding:6px 12px;font-size:13px;'
    + 'box-shadow:0 2px 8px rgba(0,0,0,.08);white-space:pre-wrap;word-break:break-word'
  item.textContent = traceId ? `${text}（TID ${traceId}）` : text
  const remove = () => item.remove()
  item.addEventListener('click', remove)
  host.appendChild(item)
  window.setTimeout(remove, 6000)
}

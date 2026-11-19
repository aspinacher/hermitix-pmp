import { StrictMode } from 'react'
import { createRoot } from 'react-dom/client'
import 'antd/dist/reset.css'
import { setMarkdownUploader, showError } from '@hermitix-orbit/plugin-ui'
import { http } from './api/http'
import App from './App'

/**
 * 全局兜底：**未捕获的运行时错误**与 **Promise 拒绝**也弹出来——
 * 否则这类错误只落在控制台，页面「什么都没发生」。
 *
 * <p>**不给客户端 TID**：TID 只由后端生成（见 `TraceContext`），客户端自造的 id 与服务端日志
 * 无对应，显示出来反而误导排查。这类纯客户端错误如实只显示消息，详情看控制台。</p>
 */
function installGlobalErrorHandlers(): void {
  window.addEventListener('unhandledrejection', (event) => {
    event.preventDefault()
    showError(event.reason)
  })
  window.addEventListener('error', (event) => {
    // 资源加载失败（img/script）没有 error 对象，跳过，避免噪音
    if (event.error) {
      showError(event.error)
    }
  })
}

installGlobalErrorHandlers()

// 长文本编辑器的图片 / 附件上传：走内核上传口（登录上传 → 匿名 token 读），编辑器粘贴 / 拖拽时调用
setMarkdownUploader(async (file) => {
  const result = await http.upload<{ url: string }>('/api/v1/me/uploads', file)
  return result.url
})

/**
 * **弹窗限制在视口内**（S-82，全局一次注入）：长表单 / 多编辑器的弹窗不再把弹窗顶出屏幕——
 * 弹窗自己滚，确定 / 取消按钮恒在底部可达。
 *
 * <p>为什么在入口注入而不是 markdown 门面：这是**全局弹窗行为**（与编辑器无关——antd Modal
 * 默认不限制最大高度），而默认编辑器引擎 `plain` 不渲染任何富文本样式，挂在门面里会漏。</p>
 */
const MODAL_VIEWPORT_CSS = `
.ant-modal { max-height: calc(100vh - 32px); display: flex; flex-direction: column; }
.ant-modal .ant-modal-content { display: flex; flex-direction: column; overflow: hidden; max-height: inherit; }
.ant-modal .ant-modal-body { flex: 1 1 auto; overflow-y: auto; min-height: 0; }
`
document.head.appendChild(Object.assign(document.createElement('style'), { textContent: MODAL_VIEWPORT_CSS }))

/**
 * 前端入口。
 *
 * <p><b>主题与 antd 上下文都在 {@link App} 里</b>（S-232 P2）：`ThemeProvider` 要读当前用户
 * （用户级外观覆盖按用户 id 隔离）⇒ 必须在 `AuthProvider` **之内**；
 * 而它带的 `ConfigProvider` 要包住 `AntdApp` ⇒ `message`/`modal` 才拿得到主题。
 * 两头都在 `App.tsx` 里嵌套才对。</p>
 *
 * <p><b>`autoInsertSpace: false`</b>（2026-11-08）：antd 默认会把**两个汉字**的按钮文字
 * 拆成「部 署」「停 止」——那是它为**英文**准备的（中英混排时单词更易读）。
 * 但本平台是**中文界面**，中文词中间插空格是错的（实测 IDE 工具条一排按钮全是「部 置」那样）。
 * 关掉它：中文按钮就是「部署」「停止」。</p>
 */
createRoot(document.getElementById('root')!).render(
  <StrictMode>
    <App />
  </StrictMode>,
)

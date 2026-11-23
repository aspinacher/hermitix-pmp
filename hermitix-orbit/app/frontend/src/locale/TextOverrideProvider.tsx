import { useEffect, type ReactNode } from 'react'
import { useLocation } from 'react-router-dom'
import { applyTextBundle, resetTextOverrides, setTextLocale, type TextOverrideBundle } from '@hermitix-orbit/plugin-ui'
import { http } from '../api/http'
import { useAuth } from '../auth/AuthContext'
import { useLocale } from './LocaleContext'

/**
 * **提示文本覆盖的挂接点**（S-129，22 册 §三/§六）：把后端的覆盖包装进前端覆盖 store。
 *
 * <p><b>拉取与失效时机（22 册 §三「即时生效机制」）</b>：</p>
 * <ul>
 *   <li>登录后应用启动：拉一次 bundle（内存缓存，不落 localStorage——刷新重拉，免失效管理）；</li>
 *   <li>管理员保存：配置页直接更新 store（本会话即时生效），不经本 Provider；</li>
 *   <li>其他在线会话：**路由切换时惰性 revalidate**（If-None-Match，304 免载、变更才重拉）——
 *       秒~分钟级准即时，不打断他人正在填的表单。</li>
 * </ul>
 *
 * <p><b>失效模式（22 册 §六）</b>：bundle 接口不可用 → 回落内置文案（不渲染空白），静默降级不告警。</p>
 *
 * <p><b>语言注入</b>：当前界面语言（用户 &gt; 平台默认 &gt; zh-CN，与 LocaleContext 同口径）注入
 * 覆盖层，合成顺序按它取覆盖与内置；P1 内置目录仅 zh-CN 基准，非 zh-CN 语言经合成链回落基准。</p>
 */
export function TextOverrideProvider({ children }: { children: ReactNode }) {
  const { user } = useAuth()
  const { language } = useLocale()
  const location = useLocation()

  // 当前界面语言 → 覆盖层（换语言即重绘，ConceptHint 按语言重新合成）
  useEffect(() => {
    setTextLocale(language)
  }, [language])

  // 登录后拉一次覆盖包；登出清空回落内置
  useEffect(() => {
    if (!user) {
      resetTextOverrides()
      return
    }
    void refresh()
  }, [user])

  // 路由切换惰性 revalidate：带 If-None-Match，304 = 未变更免载（location.pathname 变化才触发）
  useEffect(() => {
    if (!user) {
      return
    }
    void refresh()
  }, [user, location.pathname])

  return <>{children}</>
}

/**
 * 拉一次覆盖包：带 If-None-Match（有版本时），304 = 未变更；失败静默回落内置。
 *
 * <p>304 与请求头经 {@link http.getRaw}——普通 {@link http.get} 不带自定义头且把非 JSON 响应当错误抛，
 * 条件请求需要原样看状态码，故用 raw 口（认证与后端地址仍统一从 http 出）。</p>
 */
async function refresh(): Promise<void> {
  try {
    const response = await http.getRaw('/api/v1/system/hint-texts/bundle')
    if (response.status === 304) {
      return
    }
    if (!response.ok) {
      return
    }
    const envelope = (await response.json()) as { code: number; data?: TextOverrideBundle }
    if (envelope.code === 0 && envelope.data) {
      applyTextBundle(envelope.data)
    }
  } catch {
    // bundle 不可用：回落内置文案（22 册 §六失效模式），不打断页面
  }
}

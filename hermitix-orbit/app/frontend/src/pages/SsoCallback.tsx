import { useEffect, useRef, useState } from 'react'
import { useNavigate, useSearchParams } from 'react-router-dom'
import { Button, Result, Spin } from 'antd'
import { useAuth } from '../auth/AuthContext'

/**
 * SSO 回跳页（路由 `/auth/sso/callback`）——后端完成 OAuth/SAML 后把**铸造好的令牌**带回这里
 * （`?token=…`，失败时是 `?error=…`）。本页落令牌、拉当前用户，然后跳首页。
 *
 * <p>放**登录墙之外**：此时还没登录，这正是它要做的第一件事。</p>
 */
export default function SsoCallback() {
  const { loginWithToken } = useAuth()
  const navigate = useNavigate()
  const [params] = useSearchParams()
  const [error, setError] = useState<string | null>(null)
  const handled = useRef(false)

  useEffect(() => {
    if (handled.current) {
      return
    }
    handled.current = true
    const failure = params.get('error')
    if (failure) {
      setError(failure)
      return
    }
    const token = params.get('token')
    if (!token) {
      setError('缺少登录令牌')
      return
    }
    loginWithToken(token)
      .then(() => navigate('/', { replace: true }))
      .catch((cause) => setError((cause as Error).message || '登录失败，请重试'))
  }, [loginWithToken, navigate, params])

  return (
    <div style={{ display: 'flex', alignItems: 'center', justifyContent: 'center', minHeight: '100vh' }}>
      {error ? (
        <Result
          status="error" title="单点登录失败" subTitle={error}
          extra={<Button type="primary" onClick={() => navigate('/', { replace: true })}>返回登录</Button>}
        />
      ) : (
        <Spin description="正在登录…" />
      )}
    </div>
  )
}

import { useEffect, useState } from 'react'
import { Card, Result, Space, Spin, Tag, Typography } from 'antd'
import type { PluginPageProps } from '@hermitix-orbit/plugin-ui'
import DocBody from './DocBody'
import { docTypeLabel, type Doc } from './docTypes'

/**
 * 文档分享页（匿名，路由 `/share/docs/:token`）——**未登录也能看**。
 *
 * <p>数据来自匿名接口 `GET /api/v1/public/docs/{token}`；只读渲染，按文档类型会用对应 Viewer
 * （Markdown 渲染成品、表格 / 问卷 / 思维导图 / 流程图照原样展示）。分享取消后即 404。</p>
 */
export default function DocShare({ http, params }: PluginPageProps) {
  const token = params.token
  const [doc, setDoc] = useState<Doc | null>(null)
  const [error, setError] = useState<string | null>(null)

  useEffect(() => {
    if (!token) {
      setError('缺少分享标识')
      return
    }
    http.get<Doc>(`/api/v1/public/docs/${token}`)
      .then(setDoc)
      .catch((cause: Error) => setError(cause.message))
  }, [http, token])

  return (
    <div style={{ minHeight: '100vh', background: '#f5f5f5', padding: '32px 16px' }}>
      <div style={{ maxWidth: 960, margin: '0 auto' }}>
        <Typography.Text style={{ display: 'block', marginBottom: 12, color: '#8c8c8c' }}>
          hermitix-orbit · 文档分享
        </Typography.Text>
        {error ? (
          <Result status="404" title="分享不存在或已取消" subTitle={error} />
        ) : !doc ? (
          <Spin style={{ display: 'block', marginTop: 120 }} />
        ) : (
          <Card>
            <Space size={12} align="center" wrap style={{ marginBottom: 12 }}>
              <Typography.Title level={4} style={{ margin: 0 }}>{doc.title}</Typography.Title>
              <Tag color="blue">{docTypeLabel(doc.kind)}</Tag>
            </Space>
            <DocBody kind={doc.kind} value={doc.content ?? ''} readOnly onChange={() => undefined} />
          </Card>
        )}
      </div>
    </div>
  )
}

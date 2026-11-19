import { useEffect, useState } from 'react'
import { Card, Result, Space, Spin, Tag, Typography } from 'antd'
import type { PluginPageProps } from '@hermitix-orbit/plugin-ui'

/**
 * 看板分享页（匿名，路由 `/share/board/:token`）——**未登录也能看**的只读看板。
 *
 * <p>数据来自匿名接口 `GET /api/v1/public/board/{token}`；只读渲染阶段与卡片（标题 / 描述 / 优先级 /
 * 指派 / 标签）。分享取消后即 404。</p>
 */
interface PublicTodo { key: string; title: string; description?: string; priority?: string; assignee?: string; tags: string[] }
interface PublicLane { name: string; isDone?: boolean; color?: string; todos: PublicTodo[] }
interface PublicBoard { projectName: string; workType: string; lanes: PublicLane[] }

const PRIORITY_LABEL: Record<string, string> = { HIGH: '高', MEDIUM: '中', LOW: '低' }
const PRIORITY_COLOR: Record<string, string> = { HIGH: 'red', MEDIUM: 'orange', LOW: 'blue' }

export default function BoardShare({ http, params }: PluginPageProps) {
  const token = params.token
  const [board, setBoard] = useState<PublicBoard | null>(null)
  const [error, setError] = useState<string | null>(null)

  useEffect(() => {
    if (!token) {
      setError('缺少分享标识')
      return
    }
    http.get<PublicBoard>(`/api/v1/public/board/${token}`)
      .then(setBoard)
      .catch((cause: Error) => setError(cause.message))
  }, [http, token])

  return (
    <div style={{ minHeight: '100vh', background: '#f5f5f5', padding: '24px 16px' }}>
      <div style={{ maxWidth: 1200, margin: '0 auto' }}>
        <Typography.Text style={{ display: 'block', marginBottom: 12, color: '#8c8c8c' }}>
          hermitix-orbit · 看板分享
        </Typography.Text>
        {error ? (
          <Result status="404" title="分享不存在或已取消" subTitle={error} />
        ) : !board ? (
          <Spin style={{ display: 'block', marginTop: 120 }} />
        ) : (
          <>
            <Space size={12} align="center" wrap style={{ marginBottom: 16 }}>
              <Typography.Title level={4} style={{ margin: 0 }}>{board.projectName} · 看板</Typography.Title>
              <Tag color="blue">{board.workType}</Tag>
              <Tag>只读分享</Tag>
            </Space>
            <div style={{ display: 'flex', gap: 12, alignItems: 'flex-start', overflowX: 'auto', paddingBottom: 8 }}>
              {board.lanes.map((lane) => (
                <div key={lane.name} style={{ minWidth: 260, flex: '0 0 260px' }}>
                  <Card
                    size="small" title={lane.name}
                    styles={{ header: { borderTop: `3px solid ${lane.color || '#1677ff'}` } }}
                    extra={<Typography.Text type="secondary" style={{ fontSize: 12 }}>{lane.todos.length}</Typography.Text>}
                  >
                    <Space orientation="vertical" size={8} style={{ display: 'flex' }}>
                      {lane.todos.length === 0 && (
                        <Typography.Text type="secondary" style={{ fontSize: 12 }}>（空）</Typography.Text>
                      )}
                      {lane.todos.map((todo) => (
                        <Card key={todo.key} size="small" styles={{ body: { padding: 8 } }}>
                          <Typography.Text style={{ fontSize: 12, color: '#8c8c8c' }}>{todo.key}</Typography.Text>
                          <div style={{ fontWeight: 500, marginBottom: 4 }}>{todo.title}</div>
                          {todo.description ? (
                            <Typography.Paragraph type="secondary" style={{ fontSize: 12, marginBottom: 4 }} ellipsis={{ rows: 2 }}>
                              {todo.description}
                            </Typography.Paragraph>
                          ) : null}
                          <Space size={4} wrap>
                            {todo.priority ? <Tag color={PRIORITY_COLOR[todo.priority] ?? 'default'}>{(PRIORITY_LABEL[todo.priority] ?? todo.priority)}</Tag> : null}
                            {todo.assignee ? <Tag>{todo.assignee}</Tag> : null}
                            {(todo.tags ?? []).map((tag) => <Tag key={tag} color="geekblue">{tag}</Tag>)}
                          </Space>
                        </Card>
                      ))}
                    </Space>
                  </Card>
                </div>
              ))}
            </div>
          </>
        )}
      </div>
    </div>
  )
}

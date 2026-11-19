import { useCallback, useEffect, useState } from 'react'
import { Button, Divider, Empty, Input, Space, Tag, Typography } from 'antd'
import type { PluginPageProps } from '@hermitix-orbit/plugin-ui'
import { showError } from '@hermitix-orbit/plugin-ui'

/**
 * 卡片的**评论 + 活动流**（H-15）——嵌在卡片弹窗里。评论支持 `@用户名` 提及（高亮 + 后端广播
 * `board.mention` 事件）；活动流由写入侧记录（新建 / 移动 / 编辑 / 评论）。
 */
interface Comment {
  id: number
  content: string
  mentions?: string
  author?: string
  createTime?: string
}
interface Activity {
  id: number
  kind: string
  detail?: string
  operator?: string
  createTime?: string
}

const ACTIVITY_LABEL: Record<string, string> = {
  CREATED: '创建了卡片', MOVED: '', UPDATED: '编辑了卡片', COMMENTED: '发表了评论',
  ARCHIVED: '归档了卡片', RESTORED: '恢复了卡片',
}

/** 把正文里的 @提及 渲染成高亮片段。 */
function renderContent(text: string) {
  return text.split(/(@[A-Za-z0-9_一-龥]+)/g).map((part, index) => (
    part.startsWith('@')
      ? <Tag key={index} color="blue" style={{ marginInline: 0 }}>{part}</Tag>
      : <span key={index}>{part}</span>
  ))
}

export default function TodoComments({ http, todoId, members, canComment }: {
  http: PluginPageProps['http']; todoId: number
  members: { username: string; nickname?: string }[]; canComment: boolean
}) {
  const [comments, setComments] = useState<Comment[]>([])
  const [activity, setActivity] = useState<Activity[]>([])
  const [draft, setDraft] = useState('')
  const [busy, setBusy] = useState(false)

  const load = useCallback(async () => {
    const [c, a] = await Promise.all([
      http.get<Comment[]>(`/api/v1/todos/${todoId}/comments`).catch(() => [] as Comment[]),
      http.get<Activity[]>(`/api/v1/todos/${todoId}/activity`).catch(() => [] as Activity[]),
    ])
    setComments(c ?? [])
    setActivity(a ?? [])
  }, [http, todoId])

  useEffect(() => { void load() }, [load])

  async function post() {
    if (!draft.trim()) {
      return
    }
    setBusy(true)
    try {
      await http.post(`/api/v1/todos/${todoId}/comments`, { content: draft.trim() })
      setDraft('')
      await load()
    } catch (cause) {
      showError(cause)
    } finally {
      setBusy(false)
    }
  }

  async function remove(comment: Comment) {
    try {
      await http.del(`/api/v1/todos/${todoId}/comments/${comment.id}`)
      await load()
    } catch (cause) {
      showError(cause)
    }
  }

  return (
    <div>
      <Divider titlePlacement="start" plain style={{ margin: '4px 0 12px' }}>评论与活动</Divider>
      <Space orientation="vertical" size={8} style={{ display: 'flex' }}>
        {comments.length === 0 && <Typography.Text type="secondary">还没有评论</Typography.Text>}
        {comments.map((comment) => (
          <div key={comment.id} style={{ background: '#fafafa', borderRadius: 6, padding: '6px 10px' }}>
            <Space size={8} style={{ display: 'flex', justifyContent: 'space-between' }}>
              <Typography.Text strong style={{ fontSize: 13 }}>{comment.author ?? '—'}</Typography.Text>
              <Space size={8}>
                <Typography.Text type="secondary" style={{ fontSize: 12 }}>{comment.createTime ?? ''}</Typography.Text>
                <Typography.Link style={{ fontSize: 12 }} onClick={() => void remove(comment)}>删除</Typography.Link>
              </Space>
            </Space>
            <div style={{ whiteSpace: 'pre-wrap', marginTop: 2 }}>{renderContent(comment.content)}</div>
          </div>
        ))}

        {canComment && (
          <Space orientation="vertical" size={6} style={{ display: 'flex' }}>
            <Input.TextArea
              autoSize={{ minRows: 3, maxRows: 8 }} value={draft} onChange={(event) => setDraft(event.target.value)}
              placeholder="写评论；用 @用户名 提及成员（如 @qa01 帮忙看下）"
            />
            <Space>
              <Button type="primary" size="small" loading={busy} onClick={() => void post()}>发表评论</Button>
              {members.length > 0 && (
                <Typography.Text type="secondary" style={{ fontSize: 12 }}>
                  可提及：{members.slice(0, 8).map((m) => `@${m.username}`).join(' ')}
                </Typography.Text>
              )}
            </Space>
          </Space>
        )}
      </Space>

      <Divider titlePlacement="start" plain style={{ margin: '16px 0 8px' }}>活动</Divider>
      {activity.length === 0
        ? <Empty image={Empty.PRESENTED_IMAGE_SIMPLE} description="暂无活动" />
        : (
          <Space orientation="vertical" size={2} style={{ display: 'flex' }}>
            {activity.map((item) => (
              <Typography.Text key={item.id} type="secondary" style={{ fontSize: 12 }}>
                {item.operator ?? '—'} {item.detail || ACTIVITY_LABEL[item.kind] || item.kind}
                <Typography.Text type="secondary" style={{ fontSize: 12, marginLeft: 8 }}>{item.createTime ?? ''}</Typography.Text>
              </Typography.Text>
            ))}
          </Space>
        )}
    </div>
  )
}

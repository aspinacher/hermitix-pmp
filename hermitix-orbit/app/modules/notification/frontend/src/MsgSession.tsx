import { useCallback, useEffect, useRef, useState } from 'react'
import { Alert, Button, Card, Empty, Input, Space, Tag, Typography, message } from 'antd'
import { PageTitle, showError } from '@hermitix-orbit/plugin-ui'
import type { PluginPageProps } from '@hermitix-orbit/plugin-ui'

/**
 * S-88 P1：项目会话（22 册 §2.4——页头「消息」抽屉的承载页；msg.session 路由）。
 *
 * <p>对接 S-88 batch-1 的四端点（plugin.json 清单声明的 msg 域四接口：列/发/读/建频道）：消息流（最近 200 条，按 id 升序显示）+
 * 发送框（服务端解析 `@ 指令`——`@全部`/`@角色:X`/`@成员:X`）+ 未识别提及提示。
 * 发送框仅 `msg:create`（CONTRIBUTOR 及以上）可见。</p>
 */
interface MsgEntry {
  id: number
  body: string
  mentionsJson?: string
  createTime?: string
  authorUsername?: string
  authorNickname?: string
}

/** 显示名：昵称优先，无昵称回用户名（与列表页作者列口径一致）。 */
function displayName(entry: MsgEntry): string {
  return entry.authorNickname || entry.authorUsername || '?'
}

export default function MsgSession({ http, hasPermission, params, workType, user }: PluginPageProps) {
  const slug = params.slug
  const wt = workType || 'functional'
  const canManage = hasPermission('msg:create')
  const [entries, setEntries] = useState<MsgEntry[]>([])
  const [loading, setLoading] = useState(false)
  const [text, setText] = useState('')
  const [sending, setSending] = useState(false)
  const [warnings, setWarnings] = useState<string[]>([])
  const listRef = useRef<HTMLDivElement>(null)

  const load = useCallback(async () => {
    if (!slug) return
    setLoading(true)
    try {
      const data = await http.get<MsgEntry[]>(
        `/api/v1/msg/entries`)
      // 服务端返回最近 200 条（降序）；会话流按 id 升序显示
      const list = (Array.isArray(data) ? data : []).slice().reverse()
      setEntries(list)
      setWarnings([])
    } catch (e) {
      showError(e)
    } finally {
      setLoading(false)
    }
  }, [http, wt])

  useEffect(() => {
    void load()
  }, [load])

  // 新消息到达时滚到底部
  useEffect(() => {
    if (listRef.current) {
      listRef.current.scrollTop = listRef.current.scrollHeight
    }
  }, [entries])

  const send = useCallback(async () => {
    const body = text.trim()
    if (!body || !slug) return
    setSending(true)
    try {
      await http.post(`/api/v1/msg/entries`, { body })
      setText('')
      await load()
      message.success('已发送')
    } catch (e) {
      showError(e)
    } finally {
      setSending(false)
    }
  }, [http, wt, text, load])

  return (
    <div style={{ maxWidth: 860, margin: '0 auto' }}>
      <PageTitle text="项目会话" />
      <Space style={{ marginBottom: 12 }}>
        <Tag color="blue">默认频道</Tag>
        <Typography.Text type="secondary">
          @全部（仅维护者）· @角色:MAINTAINER · @成员:用户名 —— 未识别的 @ 当普通文本
        </Typography.Text>
      </Space>
      <Card
        size="small"
        styles={{ body: { padding: 12 } }}
      >
        <div
          ref={listRef}
          style={{ maxHeight: 460, overflowY: 'auto', display: 'flex', flexDirection: 'column', gap: 10 }}
        >
          {entries.length === 0 && !loading && (
            <Empty description="还没有消息——发第一条吧。" />
          )}
          {entries.map((entry) => (
            <div key={entry.id}>
              <Space size={8}>
                <Typography.Text strong>{displayName(entry)}</Typography.Text>
                <Typography.Text type="secondary" style={{ fontSize: 12 }}>
                  {entry.createTime}
                </Typography.Text>
              </Space>
              <div style={{ whiteSpace: 'pre-wrap' }}>{entry.body}</div>
            </div>
          ))}
        </div>
      </Card>
      {warnings.length > 0 && (
        <Alert
          type="warning"
          showIcon
          style={{ marginTop: 8 }}
          message={warnings.join('；')}
        />
      )}
      {canManage ? (
        <Space.Compact style={{ width: '100%', marginTop: 12 }}>
          <Input
            value={text}
            onChange={(e) => setText(e.target.value)}
            onPressEnter={() => void send()}
            placeholder={user ? `以 ${user.username} 发言（支持 @ 指令）` : '发言（支持 @ 指令）'}
            disabled={sending}
          />
          <Button type="primary" loading={sending} onClick={() => void send()}>
            发送
          </Button>
        </Space.Compact>
      ) : (
        <Typography.Text type="secondary" style={{ display: 'block', marginTop: 12 }}>
          只读查看（发言需要 CONTRIBUTOR 及以上权限）。
        </Typography.Text>
      )}
    </div>
  )
}

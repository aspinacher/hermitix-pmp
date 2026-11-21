import { useCallback, useEffect, useState } from 'react'
import { Button, DatePicker, Divider, Input, InputNumber, Space, Tag, Typography, message } from 'antd'
import dayjs from 'dayjs'
import type { PluginPageProps } from '@hermitix-orbit/plugin-ui'
import { showError } from '@hermitix-orbit/plugin-ui'

/**
 * 卡片的**工时登记**（H-15）——嵌在卡片弹窗里。按次登记「小时数 + 备注 + 日期」，卡片合计由后端算。
 */
interface Worklog {
  id: number
  hours: number
  note?: string
  workDate?: string
  author?: string
  createTime?: string
}

export default function TodoWorklog({ http, todoId, canLog }: {
  http: PluginPageProps['http']; todoId: number; canLog: boolean
}) {
  const [items, setItems] = useState<Worklog[]>([])
  const [total, setTotal] = useState(0)
  const [hours, setHours] = useState<number | null>(1)
  const [note, setNote] = useState('')
  const [workDate, setWorkDate] = useState<dayjs.Dayjs>(dayjs())
  const [busy, setBusy] = useState(false)

  const load = useCallback(async () => {
    const data = await http.get<{ items: Worklog[]; totalHours: number }>(`/api/v1/todos/${todoId}/worklogs`)
      .catch(() => null)
    setItems(data?.items ?? [])
    setTotal(data?.totalHours ?? 0)
  }, [http, todoId])

  useEffect(() => { void load() }, [load])

  async function post() {
    if (!hours || hours <= 0) {
      message.error('请填写正数工时')
      return
    }
    setBusy(true)
    try {
      await http.post(`/api/v1/todos/${todoId}/worklogs`,
        { hours, note: note.trim() || null, workDate: workDate.format('YYYY-MM-DD') })
      setNote('')
      setHours(1)
      await load()
    } catch (cause) {
      showError(cause)
    } finally {
      setBusy(false)
    }
  }

  async function remove(row: Worklog) {
    try {
      await http.del(`/api/v1/todos/${todoId}/worklogs/${row.id}`)
      await load()
    } catch (cause) {
      showError(cause)
    }
  }

  return (
    <div>
      <Divider titlePlacement="start" plain style={{ margin: '16px 0 8px' }}>
        工时 <Tag color="blue" style={{ marginInlineStart: 6 }}>合计 {total} 小时</Tag>
      </Divider>
      <Space orientation="vertical" size={6} style={{ display: 'flex' }}>
        {items.length === 0 && <Typography.Text type="secondary">还没有工时记录</Typography.Text>}
        {items.map((row) => (
          <Space key={row.id} size={8} style={{ display: 'flex', justifyContent: 'space-between' }}>
            <Typography.Text style={{ fontSize: 13 }}>
              <Typography.Text strong>{row.hours}</Typography.Text> 小时
              {row.note ? ` · ${row.note}` : ''}
            </Typography.Text>
            <Space size={8}>
              <Typography.Text type="secondary" style={{ fontSize: 12 }}>
                {row.workDate ?? ''} {row.author ?? ''}
              </Typography.Text>
              <Typography.Link style={{ fontSize: 12 }} onClick={() => void remove(row)}>删除</Typography.Link>
            </Space>
          </Space>
        ))}
        {canLog && (
          <Space size={8} wrap style={{ marginTop: 2 }}>
            <InputNumber min={0.5} step={0.5} value={hours} onChange={setHours} style={{ width: 100 }} addonAfter="小时" />
            <DatePicker value={workDate} onChange={(value) => value && setWorkDate(value)} style={{ width: 140 }} />
            <Input
              placeholder="做了什么（可选）" value={note} onChange={(event) => setNote(event.target.value)}
              style={{ width: 220 }}
            />
            <Button type="primary" size="small" loading={busy} onClick={() => void post()}>登记工时</Button>
          </Space>
        )}
      </Space>
    </div>
  )
}

import { useCallback, useEffect, useState } from 'react'
import { Alert, Button, Card, Input, Popconfirm, Space, Table, Tag, Typography, message } from 'antd'
import { http } from '../api/http'

/**
 * 定时任务管理台（仅平台管理员，S-302 P0）。
 *
 * <p>消费内核 `SchedulerRoutes` 的三条路由：清单（GET /system/scheduler）、
 * 立即全跑（POST /system/scheduler/run，应急与验证）、cron 试算（GET /next-runs，登录即可）。
 * 放宿主的原因与「系统状态」相同：它描述的是**平台本身**——没有插件时也必须看得到。</p>
 *
 * <p>每行附「接下来 5 次」试算（按该行 cron 即时查询）；底部 cron 沙盒可试任意表达式，
 * 写错当场红字（S-44 的第二处消费）。</p>
 */
interface SchedulerTask {
  plugin: string
  key: string
  cron: string
}

interface NextRuns {
  valid: boolean
  next?: string[]
  error?: string
}

export default function SystemScheduler() {
  const [tasks, setTasks] = useState<SchedulerTask[]>([])
  const [error, setError] = useState<string | null>(null)
  const [busy, setBusy] = useState(false)
  /** 每行试算缓存：key → NextRuns */
  const [previews, setPreviews] = useState<Record<string, NextRuns>>({})
  /** cron 沙盒 */
  const [sandbox, setSandbox] = useState('0 30 3 * * ?')
  const [sandboxResult, setSandboxResult] = useState<NextRuns | null>(null)

  const load = useCallback(async () => {
    try {
      const data = await http.get<SchedulerTask[]>('/api/v1/system/scheduler')
      setTasks(data ?? [])
      setError(null)
    } catch (cause) {
      setError(cause instanceof Error ? cause.message : String(cause))
    }
  }, [])

  useEffect(() => { void load() }, [load])

  const preview = useCallback(async (cron: string): Promise<NextRuns> => {
    try {
      return await http.get<NextRuns>(`/api/v1/system/scheduler/next-runs?cron=${encodeURIComponent(cron)}`)
    } catch (cause) {
      return { valid: false, error: cause instanceof Error ? cause.message : String(cause) }
    }
  }, [])

  /** 清单到位后逐行试算（行数少，串行即可）。 */
  useEffect(() => {
    if (tasks.length === 0) return
    let cancelled = false
    void (async () => {
      const next: Record<string, NextRuns> = {}
      for (const task of tasks) {
        next[task.plugin + ':' + task.key] = await preview(task.cron)
        if (cancelled) return
      }
      setPreviews(next)
    })()
    return () => { cancelled = true }
  }, [tasks, preview])

  async function runAll() {
    setBusy(true)
    try {
      const result = await http.post<{ ran: number }>('/api/v1/system/scheduler/run', {})
      message.success(`已立即执行全部定时任务（ran=${result?.ran ?? 0}）`)
      await load()
    } catch (cause) {
      message.error(`执行失败：${cause instanceof Error ? cause.message : String(cause)}`)
    } finally {
      setBusy(false)
    }
  }

  async function trySandbox() {
    setSandboxResult(await preview(sandbox))
  }

  if (error) {
    return <Alert type="error" showIcon message="读取定时任务失败" description={error} />
  }

  return (
    <Space orientation="vertical" size={16} style={{ display: 'flex' }}>
      <Card
        title="定时任务"
        extra={(
          <Space>
            <Button onClick={() => void load()}>刷新</Button>
            <Popconfirm
              title="立即执行全部定时任务？"
              description="忽略 cron 立刻跑一遍所有声明任务（应急与验证用）。"
              onConfirm={() => void runAll()}
            >
              <Button type="primary" danger loading={busy}>立即全跑</Button>
            </Popconfirm>
          </Space>
        )}
      >
        <Typography.Paragraph type="secondary" style={{ marginBottom: 12 }}>
          任务由各插件在清单的 <Typography.Text code>scheduledTasks</Typography.Text> 段声明（key / cron / 处理器），
          内核按 Quartz cron 到点回调。到点触发由内核心跳驱动；这里看清单、试算触发时刻、应急手动执行。
        </Typography.Paragraph>
        <Table
          size="small"
          rowKey={(row) => row.plugin + ':' + row.key}
          dataSource={tasks}
          pagination={false}
          columns={[
            { title: '插件', dataIndex: 'plugin', width: 180 },
            { title: '任务', dataIndex: 'key', width: 260 },
            {
              title: 'cron', dataIndex: 'cron', width: 180,
              render: (cron: string) => <Typography.Text code>{cron}</Typography.Text>,
            },
            {
              title: '接下来 5 次', dataIndex: 'preview',
              render: (_: unknown, row: SchedulerTask) => {
                const hit = previews[row.plugin + ':' + row.key]
                if (!hit) return <Typography.Text type="secondary">…</Typography.Text>
                if (!hit.valid) return <Tag color="red">cron 非法：{hit.error}</Tag>
                return (
                  <Typography.Text style={{ fontSize: 12 }}>
                    {(hit.next ?? []).join(' · ')}
                  </Typography.Text>
                )
              },
            },
          ]}
        />
      </Card>

      <Card title="cron 试算">
        <Space.Compact style={{ width: '100%', maxWidth: 720 }}>
          <Input
            value={sandbox}
            onChange={(event) => setSandbox(event.target.value)}
            placeholder="Quartz 六段表达式，如 0 30 3 * * ?"
          />
          <Button type="primary" onClick={() => void trySandbox()}>试算</Button>
        </Space.Compact>
        {sandboxResult && !sandboxResult.valid && (
          <Alert type="error" showIcon style={{ marginTop: 12 }} message="表达式非法" description={sandboxResult.error} />
        )}
        {sandboxResult?.valid && (
          <Typography.Paragraph style={{ marginTop: 12 }}>
            {(sandboxResult.next ?? []).map((at) => <Tag key={at}>{at}</Tag>)}
          </Typography.Paragraph>
        )}
      </Card>
    </Space>
  )
}

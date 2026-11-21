import { useCallback, useEffect, useState } from 'react'
import { Badge, Card, Input, Progress, Space, Tooltip, Typography } from 'antd'
import { DataTable, PageTitle, showError } from '@hermitix-orbit/plugin-ui'
import type { DataTableColumn } from '@hermitix-orbit/plugin-ui'
import type { PluginPageProps } from '@hermitix-orbit/plugin-ui'

/**
 * 执行节点列表。
 *
 * <p>执行调度中心的节点注册与心跳状态：`GET /api/v1/nodes`。节点由执行器主动注册并定期上报心跳，
 * 因此「最后心跳」是判断节点是否还活着的关键指标。</p>
 */
interface ExecNode {
  id: number | string
  name?: string
  /** 节点地址（主机:端口） */
  address?: string
  status?: 'ONLINE' | 'OFFLINE' | 'MAINTENANCE' | string
  /** 当前并发任务数 / 并发上限 */
  runningTasks?: number
  concurrency?: number
  cpuUsage?: number
  memoryUsage?: number
  lastHeartbeat?: string
}

/** 节点状态 → 徽标色与文案 */
const STATUS: Record<string, { color: string; text: string }> = {
  ONLINE: { color: 'green', text: '在线' },
  OFFLINE: { color: 'default', text: '离线' },
  MAINTENANCE: { color: 'orange', text: '维护中' },
}

export default function NodeList({ http, user }: PluginPageProps) {
  const [rows, setRows] = useState<ExecNode[]>([])
  const [keyword, setKeyword] = useState('')
  const [loading, setLoading] = useState(false)

  const load = useCallback(async () => {
    setLoading(true)
    try {
      const data = await http.get<ExecNode[]>('/api/v1/nodes')
      setRows(data ?? [])
    } catch (cause) {
      showError(cause)
    } finally {
      setLoading(false)
    }
  }, [http])

  useEffect(() => {
    void load()
  }, [load])

  const visible = rows.filter((node) => {
    if (!keyword) {
      return true
    }
    const haystack = `${node.name ?? ''} ${node.address ?? ''} ${node.id}`.toLowerCase()
    return haystack.includes(keyword.toLowerCase())
  })

  const columns: DataTableColumn<ExecNode>[] = [
    {
      title: '节点',
      key: 'node',
      render: (_, node) => (
        <Space orientation="vertical" size={0}>
          <Typography.Text strong>{node.name ?? node.id}</Typography.Text>
          <Typography.Text type="secondary" style={{ fontSize: 12 }}>
            {node.address ?? '—'}
          </Typography.Text>
        </Space>
      ),
    },
    {
      title: '状态',
      dataIndex: 'status', sortable: true,
      width: 120,
      render: (status?: string) => {
        const meta = STATUS[status ?? ''] ?? { color: 'default', text: status ?? '未知' }
        return <Badge color={meta.color} text={meta.text} />
      },
    },
    {
      title: '负载',
      key: 'load',
      width: 200,
      render: (_, node) =>
        node.concurrency ? (
          <Tooltip title={`并发 ${node.runningTasks ?? 0} / ${node.concurrency}`}>
            <Progress
              percent={Math.round(((node.runningTasks ?? 0) / node.concurrency) * 100)}
              size="small"
              status="active"
            />
          </Tooltip>
        ) : (
          '—'
        ),
    },
    {
      title: 'CPU',
      dataIndex: 'cpuUsage', sortable: true,
      width: 100,
      render: (value?: number) => (value === undefined ? '—' : `${Math.round(value * 100)}%`),
    },
    {
      title: '内存',
      dataIndex: 'memoryUsage', sortable: true,
      width: 100,
      render: (value?: number) => (value === undefined ? '—' : `${Math.round(value * 100)}%`),
    },
    {
      title: '最后心跳',
      dataIndex: 'lastHeartbeat', sortable: true,
      width: 180,
      render: (value?: string) => value ?? '—',
    },
  ]

  return (
    <Card
      title={<PageTitle text="执行节点" topic="executor.list" />}
      extra={
        <Input.Search
          placeholder="按名称 / 地址搜索"
          allowClear
          style={{ width: 240 }}
          onSearch={setKeyword}
        />
      }
    >
      <DataTable tableKey="executor.nodes" user={user} rowKey="id" columns={columns} dataSource={visible} loading={loading} pagination={false} />
    </Card>
  )
}

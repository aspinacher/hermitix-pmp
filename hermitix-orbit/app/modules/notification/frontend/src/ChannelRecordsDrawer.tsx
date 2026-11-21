import { useEffect, useState } from 'react'
import { Drawer, Table, Tag, Tooltip, Typography } from 'antd'
import type { PluginPageProps } from '@hermitix-orbit/plugin-ui'

/**
 * **发送记录抽屉**（S-196③）：单个渠道（或全部渠道）的投递结局流水。
 *
 * <p>数据源 `GET /api/v1/notification-channels/records`（分页，可选 channelId——
 * S-196 审计所得「有接口无页面」余项；接口自 H-9 真实投递落地起就在，此前一直没有页面消费它）。</p>
 *
 * <p>status 三值语义（Notifier）：SUCCESS 已投递 / FAILED 投递失败 / PENDING 尚未接入
 * （如 EMAIL）——三种颜色分开，失败一眼可辨。</p>
 */
interface RecordRow {
  id: number
  channelId: number
  status: string
  message: string
  createTime?: string
}

/** status → Tag 颜色（三值之外的值给中性灰，不炸） */
const STATUS_COLOR: Record<string, string> = { SUCCESS: 'green', FAILED: 'red', PENDING: 'orange' }

const PAGE_SIZE = 20

export default function ChannelRecordsDrawer({ http, channelId, channelName, onClose }: Pick<PluginPageProps, 'http'> & {
  channelId: number | null
  channelName: string
  onClose: () => void
}) {
  const [rows, setRows] = useState<RecordRow[]>([])
  const [total, setTotal] = useState(0)
  const [pageNum, setPageNum] = useState(1)
  const [loading, setLoading] = useState(false)

  useEffect(() => {
    if (channelId == null) return
    setLoading(true)
    http
      .get(`/api/v1/notification-channels/records?channelId=${channelId}&pageNum=${pageNum}&pageSize=${PAGE_SIZE}`)
      .then((page: unknown) => {
        const p = page as { list?: RecordRow[]; total?: number }
        setRows(p.list ?? [])
        setTotal(p.total ?? 0)
      })
      .finally(() => setLoading(false))
  }, [http, channelId, pageNum])

  return (
    <Drawer
      open={channelId != null}
      onClose={onClose}
      width={640}
      title={channelName ? `发送记录 · ${channelName}` : '发送记录'}
    >
      <Table<RecordRow>
        rowKey="id"
        size="small"
        loading={loading}
        dataSource={rows}
        pagination={{
          current: pageNum,
          pageSize: PAGE_SIZE,
          total,
          showSizeChanger: false,
          onChange: setPageNum,
        }}
        columns={[
          { title: '结局', dataIndex: 'status', width: 90, render: (s: string) => <Tag color={STATUS_COLOR[s] ?? 'default'}>{s}</Tag> },
          {
            title: '说明',
            dataIndex: 'message',
            ellipsis: { showTitle: false },
            render: (m: string) => (m ? <Tooltip title={m}><Typography.Text>{m}</Typography.Text></Tooltip> : '—'),
          },
          { title: '时间', dataIndex: 'createTime', width: 165 },
        ]}
      />
    </Drawer>
  )
}

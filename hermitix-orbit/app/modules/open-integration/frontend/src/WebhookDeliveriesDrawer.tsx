import { useCallback, useEffect, useRef, useState } from 'react'
import { Drawer, Table, Tag, Tooltip, Typography } from 'antd'
import type { PluginPageProps } from '@hermitix-orbit/plugin-ui'
import { deliveryStatusMeta, LONG_TEXT_ELLIPSIS, type WebhookDelivery } from './types'

/**
 * **投递日志抽屉**：单个订阅的投递流水。
 *
 * <p>数据源 `GET /api/v1/open/webhooks/{id}/deliveries`（需权限点 `open:webhook:view`），
 * 服务端分页——故页码与总数都由后端给，前端只管翻页与跟随。</p>
 *
 * <p>失败行**不隐藏**：投递失败是订阅方排查的第一现场，错误原文直接显示（超宽则省略号 + 悬停看全文），
 * 不做二次加工——加工过的错误信息会丢掉关键细节。</p>
 */
const PAGE_SIZE = 20

export default function WebhookDeliveriesDrawer({
  http,
  webhookId,
  webhookName,
  onClose,
}: Pick<PluginPageProps, 'http'> & {
  /** 目标订阅 id；ULID 字符串（null 表示抽屉未打开） */
  webhookId: string | null
  webhookName: string
  onClose: () => void
}) {
  const [rows, setRows] = useState<WebhookDelivery[]>([])
  const [total, setTotal] = useState(0)
  const [pageNum, setPageNum] = useState(1)
  const [loading, setLoading] = useState(false)
  /**
   * 请求序号：只有**最新一次**请求的结果才写进 state。
   *
   * <p>为什么不用 `alive` 标志位：抽屉切换订阅时旧请求可能后到，若照写就会把上一个订阅的行
   * 显示到新订阅下。序号比较比标志位更直白，也不必在每个 await 之后判活。</p>
   */
  const seq = useRef(0)

  /**
   * 取一页投递流水。
   *
   * <p>服务端分页，故翻页是**重新取数**而非本地切片。响应按「分页对象」与「裸数组」两种形状都认——
   * 后端若改成不分页（如只回最近若干条），页面不至于白屏。</p>
   */
  const loadPage = useCallback(
    async (next: number) => {
      if (webhookId == null) {
        return
      }
      const mine = seq.current + 1
      seq.current = mine
      setLoading(true)
      try {
        const page = await http.get<{ list?: WebhookDelivery[]; total?: number } | WebhookDelivery[]>(
          `/api/v1/open/webhooks/${webhookId}/deliveries`,
          { pageNum: next, pageSize: PAGE_SIZE },
        )
        if (seq.current !== mine) {
          return
        }
        if (Array.isArray(page)) {
          setRows(page)
          setTotal(page.length)
        } else {
          setRows(page?.list ?? [])
          setTotal(page?.total ?? 0)
        }
        setPageNum(next)
      } catch {
        if (seq.current === mine) {
          setRows([])
          setTotal(0)
        }
      } finally {
        if (seq.current === mine) {
          setLoading(false)
        }
      }
    },
    [http, webhookId],
  )

  useEffect(() => {
    if (webhookId == null) {
      // 抽屉已关：清掉上一个订阅的行，避免下次打开时先闪一屏旧数据
      seq.current += 1
      setRows([])
      setTotal(0)
      setPageNum(1)
      setLoading(false)
      return
    }
    void loadPage(1)
  }, [loadPage, webhookId])

  return (
    <Drawer
      open={webhookId != null}
      onClose={onClose}
      width={880}
      title={webhookName ? `投递记录 · ${webhookName}` : '投递记录'}
      destroyOnHidden
    >
      <Table<WebhookDelivery>
        rowKey="id"
        size="small"
        loading={loading}
        dataSource={rows}
        pagination={{
          current: pageNum,
          pageSize: PAGE_SIZE,
          total,
          showSizeChanger: false,
          showTotal: (count) => `共 ${count} 条`,
          onChange: (page) => void loadPage(page),
        }}
        locale={{ emptyText: '还没有投递记录——事件发生后这里会出现流水。' }}
        columns={[
          {
            title: '时间',
            dataIndex: 'createdAt',
            width: 180,
          },
          {
            title: '结局',
            dataIndex: 'status',
            width: 100,
            render: (status?: string) => {
              const meta = deliveryStatusMeta(status)
              return <Tag color={meta.color}>{meta.label}</Tag>
            },
          },
          {
            title: '尝试',
            dataIndex: 'attempt',
            width: 80,
          },
          {
            title: 'HTTP',
            dataIndex: 'httpStatus',
            width: 90,
          },
          {
            title: '耗时',
            dataIndex: 'latencyMs',
            width: 100,
            render: (latency?: number) => (latency === undefined || latency === null ? '—' : `${latency} ms`),
          },
          {
            title: '错误',
            dataIndex: 'errorMessage',
            ellipsis: LONG_TEXT_ELLIPSIS,
            render: (errorMessage?: string) =>
              errorMessage ? (
                <Tooltip title={errorMessage}>
                  <Typography.Text type="danger" style={{ fontSize: 12 }}>{errorMessage}</Typography.Text>
                </Tooltip>
              ) : (
                <Typography.Text type="secondary">—</Typography.Text>
              ),
          },
        ]}
      />
    </Drawer>
  )
}

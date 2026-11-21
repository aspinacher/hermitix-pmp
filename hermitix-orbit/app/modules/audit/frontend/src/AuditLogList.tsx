import { useCallback, useEffect, useState } from 'react'
import { Button, Card, Input, Popconfirm, Space, Tag, Typography, message } from 'antd'
import { DataTable, PageTitle, showError } from '@hermitix-orbit/plugin-ui'
import type { DataTableColumn } from '@hermitix-orbit/plugin-ui'
import type { PageData, PluginPageProps } from '@hermitix-orbit/plugin-ui'

/**
 * 审计日志列表。
 *
 * <p>请求级操作留痕与认证事件（登录成功/失败、改密码等）。数据来自 `GET /api/v1/audit-logs`
 * （需权限点 `system:audit:view`，由后端路由统一校验）。</p>
 *
 * <p>右上「清理过期」按保留期删除旧记录（`POST /api/v1/audit-logs/purge`，需 `system:audit:purge`）——
 * S-196 补的入口：此前只有接口与设置页的一句帮助文案，没有按钮。</p>
 */
interface AuditLog {
  id: number
  username?: string
  module?: string
  action?: string
  method?: string
  uri?: string
  ip?: string
  /** 是否成功；失败记录用于排查越权与登录爆破 */
  success?: boolean
  durationMs?: number
  detail?: string
  createTime?: string
}

export default function AuditLogList({ http, user, hasPermission }: PluginPageProps) {
  const canPurge = hasPermission('system:audit:purge')
  const [rows, setRows] = useState<AuditLog[]>([])
  const [total, setTotal] = useState(0)
  const [pageNum, setPageNum] = useState(1)
  const [pageSize, setPageSize] = useState(20)
  const [keyword, setKeyword] = useState('')
  const [loading, setLoading] = useState(false)

  const load = useCallback(async () => {
    setLoading(true)
    try {
      const data = await http.get<PageData<AuditLog>>('/api/v1/audit-logs', {
        pageNum,
        pageSize,
        keyword: keyword || undefined,
      })
      setRows(data.list ?? [])
      setTotal(data.total ?? 0)
    } finally {
      setLoading(false)
    }
  }, [http, pageNum, pageSize, keyword])

  useEffect(() => {
    void load()
  }, [load])

  /**
   * **清理过期审计日志**（S-196）：按保留期删除旧记录（保留天数取基础配置 `audit.retention.days`，
   * 默认 180 天）。此前只有接口与设置页的一句帮助文案、**没有入口**。
   */
  async function purge() {
    try {
      const data = await http.post<{ deleted: number; before: string }>('/api/v1/audit-logs/purge', {})
      message.success(`已清理 ${data?.deleted ?? 0} 条（早于 ${data?.before ?? '—'}）`)
      setPageNum(1)
      await load()
    } catch (cause) {
      showError(cause)
    }
  }

  const columns: DataTableColumn<AuditLog>[] = [
    { title: '时间', dataIndex: 'createTime', sortable: true, width: 180 },
    {
      title: '操作人',
      dataIndex: 'username', sortable: true,
      width: 140,
      render: (username?: string) => username || <Typography.Text type="secondary">匿名</Typography.Text>,
    },
    {
      title: '动作',
      key: 'action',
      width: 220,
      render: (_, log) => (
        <Space size={4} wrap>
          {log.module ? <Tag>{log.module}</Tag> : null}
          <Typography.Text>{log.action ?? '—'}</Typography.Text>
        </Space>
      ),
    },
    {
      title: '请求',
      key: 'request',
      render: (_, log) => (
        <Typography.Text code style={{ fontSize: 12 }}>
          {[log.method, log.uri].filter(Boolean).join(' ') || '—'}
        </Typography.Text>
      ),
    },
    {
      title: '来源 IP',
      dataIndex: 'ip', sortable: true,
      width: 150,
      render: (ip?: string) => ip ?? '—',
    },
    {
      title: '结果',
      dataIndex: 'success', sortable: true,
      width: 100,
      render: (success: boolean | undefined, log: AuditLog) =>
        success === undefined ? (
          '—'
        ) : (
          <Tag color={success ? 'green' : 'red'}>
            {success ? '成功' : '失败'}
            {log.durationMs !== undefined ? ` ${log.durationMs}ms` : ''}
          </Tag>
        ),
    },
  ]

  return (
    <Card
      title={<PageTitle text="审计日志" topic="audit.list" />}
      extra={
        <Space>
          {canPurge && (
            <Popconfirm title="删除早于保留期的审计记录？此操作不可撤销。" onConfirm={() => void purge()}>
              <Button danger>清理过期</Button>
            </Popconfirm>
          )}
          <Input.Search
            placeholder="按操作人 / 动作 / 路径搜索"
            allowClear
            style={{ width: 280 }}
            onSearch={(value) => {
              setPageNum(1)
              setKeyword(value.trim())
            }}
          />
        </Space>
      }
    >
      <DataTable tableKey="audit.logs" user={user}
        rowKey="id"
        columns={columns}
        dataSource={rows}
        loading={loading}
        expandable={{
          expandedRowRender: (log) => (
            <Typography.Text type="secondary">{log.detail ?? '无附加详情'}</Typography.Text>
          ),
          rowExpandable: (log) => Boolean(log.detail),
        }}
        pagination={{
          current: pageNum,
          pageSize,
          total,
          showSizeChanger: true,
          showTotal: (count) => `共 ${count} 条`,
          onChange: (page, size) => {
            setPageNum(page)
            setPageSize(size)
          },
        }}
      />
    </Card>
  )
}

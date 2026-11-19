import { useEffect, useMemo, useState } from 'react'
import { Card, Col, Row, Select, Space, Statistic, Tag, Typography } from 'antd'
import { ApiOutlined, AppstoreOutlined } from '@ant-design/icons'
import { DataTable, showError } from '@hermitix-orbit/plugin-ui'
import type { DataTableColumn } from '@hermitix-orbit/plugin-ui'
import { http } from '../api/http'
import type { ApiRoute } from '../api/types'

/**
 * 接口清单（宿主内置页，仅平台管理员）。
 *
 * <p>数据来自 `GET /api/v1/system/apis`——后端**读实时路由表**（内核 + 已启用插件）返回，
 * 因此插件启停、热加载后这份清单随之变化，不会出现「文档与实现对不上」。</p>
 *
 * <p>版式：**页头**（标题 + 说明 + 概览统计）→ **筛选**（来源 / 方法 / 关键词）→ 接口表格。
 * 来源很多（每个插件一个），故用**下拉**而非一排标签，标题不再被挤掉。</p>
 */

const METHOD_COLORS: Record<string, string> = {
  GET: 'blue',
  POST: 'green',
  PUT: 'orange',
  DELETE: 'red',
  PATCH: 'purple',
}
const METHODS = ['GET', 'POST', 'PUT', 'DELETE', 'PATCH']

export default function ApiList() {
  const [rows, setRows] = useState<ApiRoute[]>([])
  const [loading, setLoading] = useState(true)
  const [source, setSource] = useState<string>('all')
  const [method, setMethod] = useState<string>('all')

  useEffect(() => {
    http
      .get<ApiRoute[]>('/api/v1/system/apis')
      .then(setRows)
      .catch((cause) => showError(cause))
      .finally(() => setLoading(false))
  }, [])

  // 来源选项：内核 + 各插件（按接口数量降序）
  const sources = useMemo(() => {
    const counts = new Map<string, number>()
    rows.forEach((row) => counts.set(row.source, (counts.get(row.source) ?? 0) + 1))
    return [...counts.entries()].sort((a, b) => b[1] - a[1]).map(([key, count]) => ({ key, count }))
  }, [rows])

  /** 内核 / 插件统计（概览用） */
  const stats = useMemo(() => {
    const kernel = rows.filter((row) => row.source === 'kernel').length
    return { total: rows.length, kernel, plugins: sources.length - (kernel > 0 ? 1 : 0) }
  }, [rows, sources])

  const filtered = useMemo(() => rows.filter((row) => (
    (source === 'all' || row.source === source) && (method === 'all' || row.method === method)
  )), [rows, source, method])

  const columns: DataTableColumn<ApiRoute>[] = [
    {
      title: '方法',
      dataIndex: 'method', sortable: true,
      width: 96,
      render: (value: string) => <Tag color={METHOD_COLORS[value] ?? 'default'}>{value}</Tag>,
    },
    {
      title: '路径',
      dataIndex: 'path', sortable: true,
      render: (path: string) => <Typography.Text code copyable={{ text: path }}>{path}</Typography.Text>,
    },
    {
      title: '所需权限',
      dataIndex: 'permission', sortable: true,
      width: 220,
      render: (permission: string | null | undefined, row) => {
        if (permission) {
          return <Typography.Text code>{permission}</Typography.Text>
        }
        return row.anonymous ? <Tag>匿名</Tag> : <Typography.Text type="secondary">登录即可</Typography.Text>
      },
    },
    {
      title: '来源',
      dataIndex: 'source', sortable: true,
      width: 160,
      render: (value: string) =>
        value === 'kernel' ? <Tag color="geekblue">内核</Tag> : <Tag color="cyan">{value}</Tag>,
    },
  ]

  return (
    <Card
      title="接口清单"
      loading={loading}
      extra={<Typography.Text type="secondary">{stats.total} 个接口 · 随插件启停实时变化</Typography.Text>}
    >
      {/* 说明 */}
      <Typography.Paragraph type="secondary" style={{ marginTop: 0 }}>
        当前运行平台的全部接口（内核与已启用插件），由后端路由表实时生成——插件启用 / 禁用后随之增减。
      </Typography.Paragraph>

      {/* 概览 */}
      <Row gutter={24} style={{ marginBottom: 16 }}>
        <Col><Statistic title="接口总数" value={stats.total} prefix={<ApiOutlined />} /></Col>
        <Col><Statistic title="内核" value={stats.kernel} /></Col>
        <Col><Statistic title="插件" value={stats.plugins} prefix={<AppstoreOutlined />} /></Col>
      </Row>

      {/* 筛选：来源 / 方法（下拉，来源多也不挤）+ 表格自带的搜索框（方法 / 路径 / 权限码 / 来源） */}
      <Space wrap size={12} style={{ marginBottom: 12 }}>
        <Select
          value={source}
          onChange={setSource}
          showSearch
          style={{ width: 220 }}
          options={[
            { value: 'all', label: `全部来源（${stats.total}）` },
            ...sources.map((item) => ({
              value: item.key,
              label: `${item.key === 'kernel' ? '内核' : item.key}（${item.count}）`,
            })),
          ]}
        />
        <Select
          value={method}
          onChange={setMethod}
          style={{ width: 150 }}
          options={[
            { value: 'all', label: '全部方法' },
            ...METHODS.map((item) => ({ value: item, label: item })),
          ]}
        />
        <Typography.Text type="secondary">筛选后 {filtered.length} 条</Typography.Text>
      </Space>

      <DataTable
        tableKey="host.apis"
        rowKey={(row) => `${row.method} ${row.path}`}
        size="small"
        search={{ placeholder: '搜索方法 / 路径 / 权限码 / 来源', localFields: ['method', 'path', 'permission', 'source'] }}
        columns={columns}
        dataSource={filtered}
        pagination={{ pageSize: 20, showSizeChanger: true, showTotal: (total) => `共 ${total} 条` }}
      />
    </Card>
  )
}

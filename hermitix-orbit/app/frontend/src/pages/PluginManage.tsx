import { useCallback, useEffect, useState } from 'react'
import { Card, Space, Tag, Typography } from 'antd'
import { DataTable } from '@hermitix-orbit/plugin-ui'
import type { DataTableColumn } from '@hermitix-orbit/plugin-ui'
import { http } from '../api/http'
import type { PluginInfo } from '../api/types'

/**
 * 插件管理（仅平台管理员）——S-310 简化后的**只读清单**。
 *
 * <p>插件 = jar 拆分的构建产物（43 册）：随应用构建、随部署装载，无热加载/装插/市场。
 * 本页只展示当前装载了哪些 jar 及其贡献面；变更插件 = 重新构建 + 完整 deploy。</p>
 */
export default function PluginManage() {
  const [plugins, setPlugins] = useState<PluginInfo[]>([])
  const [loading, setLoading] = useState(true)

  const load = useCallback(async () => {
    setLoading(true)
    try {
      setPlugins(await http.get<PluginInfo[]>('/api/v1/plugins'))
    } finally {
      setLoading(false)
    }
  }, [])

  useEffect(() => {
    void load()
  }, [load])

  const columns: DataTableColumn<PluginInfo>[] = [
    {
      title: '插件',
      dataIndex: 'id', sortable: true,
      render: (_, plugin) => (
        <Space orientation="vertical" size={0}>
          <Typography.Text strong>{plugin.name ?? plugin.id}</Typography.Text>
          <Typography.Text type="secondary" style={{ fontSize: 12 }}>
            {plugin.id}
          </Typography.Text>
        </Space>
      ),
    },
    {
      title: '版本',
      dataIndex: 'version', sortable: true,
      width: 100,
      render: (version?: string) => version ?? '—',
    },
    {
      title: '来源',
      dataIndex: 'source', sortable: true,
      width: 120,
      render: (source?: string) => (source ? <Tag>{source}</Tag> : '—'),
    },
    {
      title: '贡献',
      key: 'contribution',
      width: 160,
      render: (_, plugin) => (
        <Typography.Text type="secondary" style={{ fontSize: 12 }}>
          权限点 {plugin.permissionCount ?? 0} · 页面 {plugin.frontendPageCount ?? 0}
        </Typography.Text>
      ),
    },
  ]

  return (
    <Card title="插件管理">
      <DataTable tableKey="host.plugins" rowKey="id" columns={columns} dataSource={plugins} loading={loading} pagination={false} />
    </Card>
  )
}

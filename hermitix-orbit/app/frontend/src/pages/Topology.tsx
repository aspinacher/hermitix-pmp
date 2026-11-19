import { useEffect, useMemo, useState } from 'react'
import { Alert, Card, Space, Spin, Tag, Tree, Typography, message } from 'antd'
import type { DataNode } from 'antd/es/tree'
import { http } from '../api/http'
import { showError } from '@hermitix-orbit/plugin-ui'
import type { ApiRoute, PluginInfo, SystemInfo } from '../api/types'

/**
 * 平台知识拓扑（宿主内置页，仅平台管理员）。
 *
 * <p>把**当前运行平台**的构成画成一棵树：内核（路由 / 认证 / 数据 / 插件运行时）与其上的
 * 各插件，每个插件再列出它对平台的贡献（权限点 / 接口 / 前端页面）。
 * 数据全部来自后端实时接口，因此插件启停后拓扑随之变化——实现即文档。</p>
 */

/** 内核的固定构成（平台自身的骨架，不随插件变化） */
const KERNEL_PILLARS = [
  { key: 'kernel.router', title: '路由与静态资源', desc: 'Jetty + 配置驱动路由 + 前端产物托管' },
  { key: 'kernel.auth', title: '认证与身份', desc: '登录 / 注册 / 令牌 / 改密码；首个注册用户即管理员' },
  { key: 'kernel.data', title: '数据访问', desc: 'HikariCP + 参数化 SQL（SQLite / MySQL）' },
  { key: 'kernel.plugin', title: '插件运行时', desc: '扫描 / 编译 / 建表 / 注册路由 / 启停热加载' },
]

export default function Topology() {
  const [plugins, setPlugins] = useState<PluginInfo[]>([])
  const [apis, setApis] = useState<ApiRoute[]>([])
  const [info, setInfo] = useState<SystemInfo | null>(null)
  const [loading, setLoading] = useState(true)

  useEffect(() => {
    Promise.all([
      http.get<PluginInfo[]>('/api/v1/plugins'),
      http.get<ApiRoute[]>('/api/v1/system/apis'),
      http.get<SystemInfo>('/api/v1/system/info'),
    ])
      .then(([pluginList, apiList, systemInfo]) => {
        setPlugins(pluginList)
        setApis(apiList)
        setInfo(systemInfo)
      })
      .catch((cause) => showError(cause))
      .finally(() => setLoading(false))
  }, [])

  const treeData = useMemo<DataNode[]>(() => {
    const apisOf = (source: string) => apis.filter((api) => api.source === source)

    const kernelNode: DataNode = {
      key: 'kernel',
      title: (
        <Space>
          <Typography.Text strong>平台内核</Typography.Text>
          <Tag color="geekblue">接口 {apisOf('kernel').length}</Tag>
        </Space>
      ),
      children: KERNEL_PILLARS.map((pillar) => ({
        key: pillar.key,
        title: (
          <Space>
            <Typography.Text>{pillar.title}</Typography.Text>
            <Typography.Text type="secondary" style={{ fontSize: 12 }}>
              {pillar.desc}
            </Typography.Text>
          </Space>
        ),
      })),
    }

    const pluginNodes: DataNode[] = plugins.map((plugin) => {
      const statusTag = plugin.loaded
        ? <Tag color="green">已加载</Tag>
        : plugin.enabled
          ? <Tag color="red">启用·加载失败</Tag>
          : <Tag>已禁用</Tag>
      return {
        key: `plugin:${plugin.id}`,
        title: (
          <Space wrap>
            <Typography.Text strong>{plugin.name ?? plugin.id}</Typography.Text>
            <Typography.Text type="secondary">{plugin.id}</Typography.Text>
            {plugin.version && <Tag>{plugin.version}</Tag>}
            {statusTag}
          </Space>
        ),
        children: [
          plugin.error && {
            key: `plugin:${plugin.id}:error`,
            title: <Typography.Text type="danger">装载失败：{plugin.error}</Typography.Text>,
          },
          {
            key: `plugin:${plugin.id}:contrib`,
            title: (
              <Space wrap>
                <Tag color="purple">权限点 {plugin.permissionCount ?? 0}</Tag>
                <Tag color="cyan">接口 {apisOf(plugin.id).length}</Tag>
                <Tag color="magenta">前端页面 {plugin.frontendPageCount ?? 0}</Tag>
              </Space>
            ),
          },
          ...apisOf(plugin.id).map((api) => ({
            key: `plugin:${plugin.id}:api:${api.method} ${api.path}`,
            title: (
              <Space>
                <Tag>{api.method}</Tag>
                <Typography.Text code>{api.path}</Typography.Text>
                {api.permission && <Typography.Text type="secondary">{api.permission}</Typography.Text>}
              </Space>
            ),
          })),
        ].filter(Boolean) as DataNode[],
      }
    })

    return [kernelNode, ...pluginNodes]
  }, [plugins, apis])

  return (
    <Card title="平台知识拓扑" loading={loading}>
      {loading ? (
        <Spin />
      ) : (
        <Space orientation="vertical" size={16} style={{ display: 'flex' }}>
          <Alert
            type="info"
            showIcon
            message="当前运行平台由「内核 + 插件」构成"
            description="内核只保留最小能力（插件运行时、认证身份、数据访问、静态资源托管）；业务能力（用例 / 计划 / 执行 / 报告 / 缺陷 / 项目管理 / 用户权限等）全部由插件以包的形式提供。下图由后端实时数据生成。"
          />
          {info && (
            <Space size={24} wrap>
              <Typography.Text type="secondary">
                版本 <Typography.Text strong>{info.version}</Typography.Text>
              </Typography.Text>
              <Typography.Text type="secondary">
                数据库 <Typography.Text strong>{info.database}</Typography.Text>
              </Typography.Text>
              <Typography.Text type="secondary">
                插件{' '}
                <Typography.Text strong>
                  {info.plugins.enabled} / {info.plugins.total}
                </Typography.Text>
              </Typography.Text>
            </Space>
          )}
          <Tree showLine defaultExpandAll selectable={false} treeData={treeData} />
        </Space>
      )}
    </Card>
  )
}

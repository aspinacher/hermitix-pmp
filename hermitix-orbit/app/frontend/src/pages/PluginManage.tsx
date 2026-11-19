import { useCallback, useEffect, useState } from 'react'
import {
  Alert, Button, Card, Form, Input, Modal, Popconfirm, Space, Switch, Tag, Tooltip, Typography, message } from 'antd'
import { DataTable, showError } from '@hermitix-orbit/plugin-ui'
import type { DataTableColumn } from '@hermitix-orbit/plugin-ui'
import { CloudDownloadOutlined, ReloadOutlined, UploadOutlined } from '@ant-design/icons'
import { http } from '../api/http'
import type { PluginCaps, PluginInfo, SystemInfo } from '../api/types'

/**
 * 插件管理（仅平台管理员）。
 *
 * <p>**为什么由宿主内置**：装插件的入口若依赖插件，就会出现「要靠插件才能装插件」的自锁
 * （见 `内核管理面.md`）。</p>
 *
 * <p>启停与卸载都是热加载：不重启 JVM，但会**原地重建应用上下文**，期间服务短暂不可用。</p>
 *
 * <p>**三个右上角入口按能力显示/隐藏**（{@link PluginCaps}，来自 `system/info`）：三分支
 * （Java / Go / Rust）共用这一份页面，而只有 Java 分支的插件是可热装载的 jar。后端没下发的
 * 能力一律按「不支持」处理——宁可少个按钮，不给用户一个点了必然报错的按钮。</p>
 */
export default function PluginManage() {
  const [plugins, setPlugins] = useState<PluginInfo[]>([])
  const [loading, setLoading] = useState(true)
  const [busyId, setBusyId] = useState<string | null>(null)
  const [installOpen, setInstallOpen] = useState(false)
  const [marketOpen, setMarketOpen] = useState(false)
  /** 插件能力面；undefined = 还没拿到（首屏）→ 三个入口都不渲染 */
  const [caps, setCaps] = useState<PluginCaps | undefined>(undefined)

  // 能力面是「**严格等于 true** 才算有」：undefined（未拿到 / 老后端没下发）与 false 同等对待，
  // 都是不显示。这样后端缺字段时前端保守降级，不会给出一个点了必然失败的按钮。
  const canUpload = caps?.upload === true
  const canMarket = caps?.market === true
  const canRescan = caps?.rescan === true

  const load = useCallback(async () => {
    setLoading(true)
    try {
      // 插件列表与能力面**并发取**（后者走 system/info，登录态必有权限），不额外增加请求轮次
      const [list, info] = await Promise.all([
        http.get<PluginInfo[]>('/api/v1/plugins'),
        http.get<SystemInfo>('/api/v1/system/info'),
      ])
      setPlugins(list)
      setCaps(info?.pluginCaps)
    } catch (cause) {
      showError(cause)
    } finally {
      setLoading(false)
    }
  }, [])

  useEffect(() => {
    void load()
  }, [load])

  /** 启停：后端会持久化状态并热加载 */
  async function toggle(plugin: PluginInfo, enabled: boolean) {
    setBusyId(plugin.id)
    try {
      await http.put(`/api/v1/plugins/${plugin.id}/enabled`, { enabled })
      message.success(`插件「${plugin.name ?? plugin.id}」已${enabled ? '启用' : '禁用'}`)
      await load()
    } catch (cause) {
      showError(cause)
    } finally {
      setBusyId(null)
    }
  }

  async function uninstall(plugin: PluginInfo) {
    setBusyId(plugin.id)
    try {
      await http.del(`/api/v1/plugins/${plugin.id}`)
      message.success(`插件「${plugin.name ?? plugin.id}」已卸载`)
      await load()
    } catch (cause) {
      showError(cause)
    } finally {
      setBusyId(null)
    }
  }

  /** 重新扫描插件目录并热加载（直接替换目录里的文件后用它） */
  async function reload() {
    setLoading(true)
    // finally 统一收口：成功与失败都不该把 `loading` 留在 true（否则按钮一直禁用）。
    // 成功路径另由 load() 收尾，失败路径就在这里放开。
    try {
      await http.post('/api/v1/plugins/reload')
      message.success('已重新扫描并热加载插件')
      await load()
    } catch (cause) {
      showError(cause)
      setLoading(false)
    }
  }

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
      title: '状态',
      key: 'status',
      width: 200,
      render: (_, plugin) => (
        <Space orientation="vertical" size={2}>
          <Switch
            checked={plugin.enabled}
            loading={busyId === plugin.id}
            onChange={(checked) => void toggle(plugin, checked)}
          />
          {plugin.loaded ? (
            <Typography.Text type="secondary" style={{ fontSize: 12 }}>
              已装载
            </Typography.Text>
          ) : (
            <Tooltip title={plugin.error}>
              <Typography.Text type="danger" style={{ fontSize: 12 }}>
                未装载
              </Typography.Text>
            </Tooltip>
          )}
        </Space>
      ),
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
    {
      title: '操作',
      key: 'actions',
      width: 100,
      render: (_, plugin) => (
        <Popconfirm
          title="卸载该插件？"
          description="会移除插件包与工作目录，且不可撤销。"
          onConfirm={() => void uninstall(plugin)}
        >
          <Button type="link" danger disabled={busyId === plugin.id}>
            卸载
          </Button>
        </Popconfirm>
      ),
    },
  ]

  return (
    <Card
      title="插件管理"
      extra={
        <Space>
          {canRescan && (
            <Button icon={<ReloadOutlined />} onClick={() => void reload()} disabled={loading}>
              重新扫描
            </Button>
          )}
          {canMarket && (
            <Button icon={<CloudDownloadOutlined />} onClick={() => setMarketOpen(true)}>
              插件市场
            </Button>
          )}
          {canUpload && (
            <Button type="primary" icon={<UploadOutlined />} onClick={() => setInstallOpen(true)}>
              上传安装
            </Button>
          )}
        </Space>
      }
    >
      {plugins.some((plugin) => plugin.enabled && !plugin.loaded) && (
        <Alert
          type="warning"
          showIcon
          style={{ marginBottom: 16 }}
          message="有插件已启用但未成功装载"
          description="把鼠标移到「未装载」上可看到原因；修正后用「重新扫描」重试。"
        />
      )}
      <DataTable tableKey="host.plugins" rowKey="id" columns={columns} dataSource={plugins} loading={loading} pagination={false} />

      {canUpload && <InstallModal open={installOpen} onClose={() => setInstallOpen(false)} onInstalled={load} />}
      {canMarket && <MarketModal open={marketOpen} onClose={() => setMarketOpen(false)} onInstalled={load} />}
    </Card>
  )
}

/** 市场条目（远程仓库 `index.json` 的一项 + 本机安装状态）。 */
interface MarketEntry {
  id: string; name?: string; version?: string; description?: string; vendor?: string
  installed?: boolean; installedVersion?: string
}

/** 插件市场（H-17）：从配置的远程仓库列出可装插件并一键安装（后端下载 + sha256 + 既有安装/签名链）。 */
function MarketModal({ open, onClose, onInstalled }: { open: boolean; onClose: () => void; onInstalled: () => void }) {
  const [entries, setEntries] = useState<MarketEntry[]>([])
  const [loading, setLoading] = useState(false)
  const [busyId, setBusyId] = useState<string | null>(null)

  const load = useCallback(async () => {
    setLoading(true)
    try {
      setEntries(await http.get<MarketEntry[]>('/api/v1/plugins/market'))
    } catch (cause) {
      showError(cause)
      setEntries([])
    } finally {
      setLoading(false)
    }
  }, [])
  useEffect(() => {
    if (open) {
      void load()
    }
  }, [open, load])

  async function install(entry: MarketEntry) {
    setBusyId(entry.id)
    try {
      await http.post('/api/v1/plugins/market/install', { id: entry.id })
      message.success(`已安装「${entry.name ?? entry.id}」`)
      await load()
      onInstalled()
    } catch (cause) {
      showError(cause)
    } finally {
      setBusyId(null)
    }
  }

  return (
    <Modal title="插件市场" open={open} onCancel={onClose} footer={null} width={720} destroyOnHidden>
      {!loading && entries.length === 0 ? (
        <Alert type="info" showIcon message="市场为空或未配置仓库地址（系统设置 › 插件市场）" />
      ) : (
        <Space orientation="vertical" size={8} style={{ display: 'flex' }}>
          {entries.map((entry) => (
            <Card key={entry.id} size="small" loading={loading}>
              <Space style={{ display: 'flex', justifyContent: 'space-between' }} align="start">
                <Space orientation="vertical" size={2}>
                  <Space>
                    <Typography.Text strong>{entry.name ?? entry.id}</Typography.Text>
                    <Tag>{entry.version ?? '?'}</Tag>
                    {entry.installed && <Tag color="green">已安装 {entry.installedVersion ?? ''}</Tag>}
                  </Space>
                  <Typography.Text type="secondary" style={{ fontSize: 12 }}>
                    {entry.description ?? ''}{entry.vendor ? ` · ${entry.vendor}` : ''}
                  </Typography.Text>
                </Space>
                <Button type="primary" size="small" loading={busyId === entry.id} onClick={() => void install(entry)}>
                  {entry.installed ? '重装' : '安装'}
                </Button>
              </Space>
            </Card>
          ))}
        </Space>
      )}
    </Modal>
  )
}

/** 上传安装插件包（multipart）；开启签名校验时须填签名 */
function InstallModal({
  open,
  onClose,
  onInstalled,
}: {
  open: boolean
  onClose: () => void
  onInstalled: () => Promise<void> | void
}) {
  const [form] = Form.useForm<{ signature?: string }>()
  const [file, setFile] = useState<File | null>(null)
  const [installing, setInstalling] = useState(false)

  async function install() {
    if (!file) {
      message.warning('请选择插件包（.zip）')
      return
    }
    const { signature } = form.getFieldsValue()
    setInstalling(true)
    try {
      const installed = await http.upload<{ id: string; name?: string }>(
        '/api/v1/plugins/install',
        file,
        signature ? { signature } : undefined,
      )
      message.success(`插件「${installed.name ?? installed.id}」已安装，去启用它`)
      setFile(null)
      form.resetFields()
      await onInstalled()
      onClose()
    } catch (cause) {
      showError(cause)
    } finally {
      setInstalling(false)
    }
  }

  return (
    <Modal
      title="上传安装插件包"
      open={open}
      onCancel={onClose}
      okText="安装"
      confirmLoading={installing}
      onOk={() => void install()}
    >
      <Form form={form} layout="vertical">
        <Form.Item label="插件包" required>
          <input
            id="plugin-file"
            type="file"
            accept=".zip"
            onChange={(event) => setFile(event.target.files?.[0] ?? null)}
          />
        </Form.Item>
        <Form.Item
          name="signature"
          label="签名"
          extra="仅在开启 hermitix-orbit.plugin.signature.enabled 时必填（Base64）"
        >
          <Input id="signature" placeholder="留空表示该部署未开启签名校验" allowClear />
        </Form.Item>
      </Form>
      <Typography.Text type="secondary" style={{ fontSize: 12 }}>
        安装后需手动启用；启用 / 卸载会原地重建应用上下文，服务短暂中断（数秒）。
      </Typography.Text>
    </Modal>
  )
}

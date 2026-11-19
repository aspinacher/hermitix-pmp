import { useCallback, useEffect, useMemo, useState } from 'react'
import {
  Button, Card, Popconfirm, Select, Space, Tabs, Tag, Tooltip, Typography, Upload, message,
} from 'antd'
import { DeleteOutlined, DownloadOutlined, PlusOutlined } from '@ant-design/icons'
import type { UploadFile } from 'antd'
import { DataTable, PageTitle, showError } from '@hermitix-orbit/plugin-ui'
import type { DataTableColumn } from '@hermitix-orbit/plugin-ui'
import type { PluginPageProps } from '@hermitix-orbit/plugin-ui'
import PerfEngineCatalog from './PerfEngineCatalog'
import PerfEngineComponents from './PerfEngineComponents'

/**
 * 性能测试 › **引擎管理**（`/perf/engines`，**平台级页**，S-158 P1 / S-34 / **S-222**）。
 *
 * <p>三个页签，是**同一件事的几面**：</p>
 * - **引擎清单**：引擎**类型**（jmeter / k6 / gatling / locust / 自定义）——「跑脚本用**哪种**
 *   压测工具」。可增删改（S-222：此前是配置里的一串文本，只能改文本不能管）。
 * - **安装包**：引擎的**某个版本包**（jmeter 5.6.3）——「装什么版本」。上传时**必须指明
 *   属于哪个引擎**，这就是**引擎 ↔ 制品的关联关系**的维护界面。
 * - **组件与角色**（S-273-P1，33 册 §二）：引擎的**组件模板清单**——组件承担什么角色、
 *   依赖谁（requires 拓扑边）、装什么形态；P2 部署方案推导按它排序。关系可配不写死。
 *
 * <p><b>为什么并成一页而不是拆两页</b>：引擎与包本来就是**同一个东西的两面**
 * （引擎是类型、包是它的版本），拆两页要来回跳。</p>
 *
 * <p><b>与「压测引擎」页签（＝资源池）的区别</b>：那一页管**机器分组**（拿哪几台压、怎么派活），
 * 本页管**装什么版本 + 有哪些引擎**。两回事，别混——03 册命名里 `spec-performance.pools`＝压测引擎。
 * 名字容易搞混，故本页叫「引擎管理」。</p>
 *
 * <p><b>平台级**（路由带 `platform: true`）：安装包属**执行机基础设施**，跟项目无关，
 * 与「全局资源池」同理。故未选项目也能进本页。</p>
 */
interface EnginePack {
  id: number
  /** 所属引擎（S-222：此前是写死的 kind，只有 JMETER / JDK 两值） */
  engineCode: string
  version: string
  filename: string
  sizeBytes?: number
  sha256?: string
  uploader?: string
  downloadToken?: string
  createTime?: string
}

/** 引擎清单里的一项（用于上传时选「所属引擎」）。 */
interface EngineMeta {
  id: number
  code: string
  name: string
}

/** 只接受官方发布包的扩展名（与后端 `PerfEngineHandler.ARCHIVE_EXTENSIONS` 一致，仅供前端早拦）。 */
const ACCEPT = '.zip,.tar.gz,.tgz'

export default function PerfEnginePacks(props: PluginPageProps) {
  const { http, hasPermission } = props
  const [rows, setRows] = useState<EnginePack[]>([])
  const [loading, setLoading] = useState(false)
  const [uploading, setUploading] = useState(false)
  /** 域选择器（39 册 件④：引擎管理页跨域化；默认 PERF——既有用户零感知）。 */
  const [domain, setDomain] = useState<string>('PERF')
  /** 所属引擎（上传时必填——这就是关联关系的维护处） */
  const [engineCode, setEngineCode] = useState<string>('')
  const [engines, setEngines] = useState<EngineMeta[]>([])
  /** 按引擎过滤（从「引擎清单」页签点「查看安装包」跳过来时带上） */
  const [filter, setFilter] = useState<string>('')

  const canManage = hasPermission('engine:manage:platform')
  // T-3 第七批：批量删除选中集（同前六批模式）
  const [selectedIds, setSelectedIds] = useState<number[]>([])

  const load = useCallback(async () => {
    setLoading(true)
    try {
      setRows((await http.get<EnginePack[]>(`/api/v1/perf-engines?domain=${encodeURIComponent(domain)}`)) ?? [])
    } catch (cause) {
      showError(cause)
    } finally {
      setLoading(false)
    }
  }, [http, domain])

  /** 引擎清单（上传时的「所属引擎」下拉）。 */
  const loadEngines = useCallback(async () => {
    try {
      const list = (await http.get<EngineMeta[]>(`/api/v1/perf-engines/catalog?domain=${encodeURIComponent(domain)}`)) ?? []
      setEngines(list)
      // 默认选第一个引擎——「所属引擎」是必填的，默认选好省一次操作
      setEngineCode((prev) => prev || (list[0]?.code ?? ''))
    } catch (cause) {
      showError(cause)
    }
  }, [http, domain])

  useEffect(() => { void load() }, [load])
  useEffect(() => { void loadEngines() }, [loadEngines])

  /** 下载原始字节。 |
   *  这里**不能走 `http.get`**：后端回的是 `RawBytes`（原始二进制、不套信封），
   *  而 `http.get` 会去 `response.json()` —— 二进制当场解析失败。
   *  故走 `http.downloadRaw`（S-232 P1：把这两处**手写 fetch** 收进 http.ts，
   *  否则前端加可配置后端地址时它们会漏改）。 */
  async function download(row: EnginePack) {
    try {
      const blob = await http.downloadRaw(`/api/v1/perf-engines/${row.id}/download`)
      const url = URL.createObjectURL(blob)
      const link = document.createElement('a')
      link.href = url
      link.download = row.filename
      link.click()
      URL.revokeObjectURL(url)
    } catch (cause) {
      showError(cause)
    }
  }

  async function remove(row: EnginePack) {
    try {
      await http.del(`/api/v1/perf-engines/${row.id}`)
      message.success('安装包已删除')
      await load()
    } catch (cause) {
      showError(cause)
    }
  }

  /** T-3 批量删除：逐条删，allSettled 兜底——在用安装包后端会拒删，部分失败如实报数 */
  async function batchRemove() {
    const results = await Promise.allSettled(selectedIds.map((id) => http.del(`/api/v1/perf-engines/${id}`)))
    const ok = results.filter((r) => r.status === 'fulfilled').length
    const fail = results.length - ok
    message.success(`已删除 ${ok} 个安装包${fail > 0 ? `，失败 ${fail} 个（多为在用保护）` : ''}`)
    setSelectedIds([])
    await load()
  }

  async function upload(file: UploadFile) {
    const origin = file.originFileObj
    if (!origin) {
      return
    }
    if (!engineCode) {
      message.error('请先选择这个包属于哪个引擎')
      return
    }
    setUploading(true)
    try {
      await http.upload('/api/v1/perf-engines', origin as File, { engineCode, domain })
      message.success(`已上传 ${origin.name}`)
      await load()
    } catch (cause) {
      showError(cause)
    } finally {
      setUploading(false)
    }
  }

  /** 引擎 code → 展示名。 */
  const engineName = useMemo(() => {
    const map = new Map<string, string>()
    engines.forEach((item) => map.set(item.code, item.name))
    return (code: string) => map.get(code) ?? code
  }, [engines])

  const columns: DataTableColumn<EnginePack>[] = [
    {
      title: '所属引擎', dataIndex: 'engineCode', width: 140,
      render: (value: string) => <Tag color="blue">{engineName(value)}</Tag>,
    },
    {
      title: '版本', dataIndex: 'version', width: 240,
      render: (value: string) => <Typography.Text strong>{value}</Typography.Text>,
    },
    {
      title: '文件名', dataIndex: 'filename', width: 240, ellipsis: true,
      render: (value?: string) => <Typography.Text type="secondary">{value || '—'}</Typography.Text>,
    },
    {
      title: '大小', dataIndex: 'sizeBytes', width: 110,
      render: (value?: number) => (value ? `${Math.round(value / 1024 / 1024)} MB` : '—'),
    },
    {
      title: 'SHA256', dataIndex: 'sha256', width: 200, ellipsis: true,
      render: (value?: string) => (
        <Tooltip title={value}>
          <Typography.Text type="secondary" style={{ fontSize: 12 }}>
            {value ? `${value.slice(0, 12)}…` : '—'}
          </Typography.Text>
        </Tooltip>
      ),
    },
    {
      title: '上传人', dataIndex: 'uploader', width: 110,
      render: (value?: string) => value || '—',
    },
    {
      title: '上传时间', dataIndex: 'createTime', width: 170,
      render: (value?: string) => <Typography.Text type="secondary">{value || '—'}</Typography.Text>,
    },
    {
      title: '操作', key: 'actions', width: 150, fixed: 'right' as const, resizable: false, alwaysShow: true,
      render: (_: unknown, row: EnginePack) => (
        <Space size={4}>
          <Button type="link" icon={<DownloadOutlined />} onClick={() => void download(row)}>下载</Button>
          {canManage && (
            <Popconfirm title={`删除安装包 ${row.version}？`} onConfirm={() => void remove(row)}>
              <Button type="link" danger icon={<DeleteOutlined />}>删除</Button>
            </Popconfirm>
          )}
        </Space>
      ),
    },
  ]

  const shown = filter ? rows.filter((row) => row.engineCode === filter) : rows

  /** 安装包页签的内容。 */
  const packsTab = (
    <Card
      title={<PageTitle text="安装包" topic="perf.enginePacks" />}
      extra={(
        <Space>
          <Select
            value={filter}
            onChange={setFilter}
            options={[
              { value: '', label: '全部引擎' },
              ...engines.map((item) => ({ value: item.code, label: item.name })),
            ]}
            style={{ width: 160 }}
            aria-label="按引擎过滤"
          />
          {canManage && (
            <>
              <Select
                value={engineCode}
                onChange={setEngineCode}
                options={engines.map((item) => ({ value: item.code, label: item.name }))}
                placeholder="所属引擎"
                style={{ width: 160 }}
                aria-label="所属引擎"
              />
              <Upload
                accept={ACCEPT}
                showUploadList={false}
                beforeUpload={(file) => { void upload(file); return false }}
                disabled={uploading || !engineCode}
              >
                <Button type="primary" icon={<PlusOutlined />} loading={uploading}>上传安装包</Button>
              </Upload>
                {selectedIds.length > 0 && (
                  <Popconfirm title={`确认删除选中的 ${selectedIds.length} 个安装包？`} onConfirm={() => void batchRemove()}>
                    <Button danger>批量删除（{selectedIds.length}）</Button>
                  </Popconfirm>
                )}
            </>
          )}
        </Space>
      )}
    >
      <DataTable<EnginePack>
        tableKey="perf.enginePacks"
        user={{ hasPermission } as never}
        rowKey="id"
        rowSelection={canManage ? { selectedRowKeys: selectedIds, onChange: (keys) => setSelectedIds(keys as number[]) } : undefined}
        size="small"
        loading={loading}
        dataSource={shown}
        columns={columns}
        search={{ placeholder: '搜索版本 / 文件名', localFields: ['version', 'filename'] }}
        pagination={{ pageSize: 20, showSizeChanger: false, showTotal: (total) => `共 ${total} 条` }}
      />
      <Typography.Paragraph type="secondary" style={{ marginTop: 12, marginBottom: 0 }}>
        上传后版本名由**包内顶级目录**决定（不用填）；上传同时生成**匿名下载令牌**，
        供部署命令在目标机上自行拉包。本页管「**装什么版本**」，机器分组见「压测引擎」页；
        **哪个引擎有哪些包**见「引擎清单」页签。
      </Typography.Paragraph>
    </Card>
  )

  return (
    <Card
      title={<PageTitle text="引擎管理" topic="perf.engines" />}
      extra={(
        <Select
          value={domain}
          onChange={(value) => { setDomain(value); setEngineCode(''); setFilter('') }}
          options={[
            { value: 'PERF', label: '性能域（PERF）' },
            { value: 'MOCK', label: '挡板域（MOCK）' },
          ]}
          style={{ width: 170 }}
          aria-label="域"
        />
      )}
      styles={{ body: { paddingTop: 12 } }}
    >
      <Tabs
        defaultActiveKey="packs"
        items={[
          { key: 'catalog', label: '引擎清单', children: <PerfEngineCatalog {...props} domain={domain} /> },
          { key: 'packs', label: '安装包', children: packsTab },
          { key: 'components', label: '组件与角色', children: <PerfEngineComponents {...props} /> },
        ]}
      />
    </Card>
  )
}

import { useCallback, useEffect, useMemo, useState } from 'react'
import {
  Button, Card, Modal, Popconfirm, Select, Space, Tag, Tooltip, Typography, Upload, message,
} from 'antd'
import { DeleteOutlined, DownloadOutlined, PlusOutlined, SettingOutlined } from '@ant-design/icons'
import type { UploadFile } from 'antd'
import { DataTable, PageTitle, showError } from '@hermitix-orbit/plugin-ui'
import type { DataTableColumn } from '@hermitix-orbit/plugin-ui'
import type { PluginPageProps } from '@hermitix-orbit/plugin-ui'
import ArtifactCategories from './ArtifactCategories'
import ArtifactCategoryModal from './ArtifactCategoryModal'
import type { ArtifactCategory } from './ArtifactCategoryModal'

/**
 * 平台 › **制品库**（`/artifacts`，**平台级页**，S-224 重设计）。
 *
 * <p><b>布局（主从）</b>：左栏「分类」（带制品计数）· 右侧「该分类下的制品表」。
 * 此前是一张**十列**大表 + 页头两个 Select（一个过滤、一个选上传分类）——
 * **分类连个管理位都没有**，上传还要手动在下拉里选一次，分类一多下拉就长。</p>
 *
 * <p><b>为什么分类是左栏而不是下拉</b>：分类是制品的天然第一层切分，且
 * 「新增分类」与「看某类有哪些包」是同一页里最常见的一组动作。
 * 下拉方案里分类没有管理位，分类一多就难用。</p>
 *
 * <p><b>为什么砍掉两列</b>：文件名（放进名称的 tooltip——它对用户是技术细节）、
 * 上传时间（默认不显示，列设置里可开——时间戳列占宽且少有人看）。
 * 制品有 sha256 / 大小等需横向对比的列，故**保留表格而不是卡片**。</p>
 *
 * <p><b>它现在是插件，不是内核</b>（S-166 2026-11-06 把制品下沉内核，S-166 回退改做
 * 公共组件插件）。页面上看不出区别；区别在别处：没有它时，编排与引擎部署会**自己失效**
 * 而不是读一张读不到的表。</p>
 */
/**
 * **「谁在用这个制品」**的一组引用方（S-234 P6）。
 *
 * <p>{@code source}＝引用方种类（挡板实例 / 引擎包 / 动作），
 * {@code items}＝具体是哪几个（id + 名字）——**只给计数，用户不知道该改哪个**。</p>
 */
interface UsageItem {
  id: number
  /** 引用方的稳定键或归属标识（引擎 code / 归属系统 code）。 */
  ref?: string
  /** 引用方的名字。 */
  label?: string
}

/** 一组引用方（同一类）。 */
interface UsageGroup {
  source: string
  count: number
  items?: UsageItem[]
}

interface Artifact {
  id: number
  category: string
  name: string
  version?: string
  filename: string
  sizeBytes?: number
  mime?: string
  sha256?: string
  description?: string
  uploader?: string
  createTime?: string
}

export default function Artifacts({ http, hasPermission }: PluginPageProps) {
  const [rows, setRows] = useState<Artifact[]>([])
  /** 「正在被谁用」的弹窗（S-234 P6）：删除被拦时把清单摆出来。 */
  const [usageTarget, setUsageTarget] = useState<{ row: Artifact; usages: UsageGroup[] } | null>(null)
  /** 正在等确认删除的制品 id（**受控 Popconfirm**——要先查 usages 才决定弹不弹）。 */
  const [confirmDeleteId, setConfirmDeleteId] = useState<number | null>(null)
  const [categories, setCategories] = useState<ArtifactCategory[]>([])
  const [loading, setLoading] = useState(false)
  const [uploading, setUploading] = useState(false)
  /** 选中的分类 code（空 = 全部）。 */
  const [selected, setSelected] = useState<string>('')
  /** 上传弹窗（选分类 + 选文件，一个动作）。 */
  const [uploadOpen, setUploadOpen] = useState(false)
  const [uploadCategory, setUploadCategory] = useState<string>('')
  const [manageOpen, setManageOpen] = useState(false)

  const canManage = hasPermission('artifact:manage:platform')

  const load = useCallback(async () => {
    setLoading(true)
    try {
      setRows((await http.get<Artifact[]>('/api/v1/artifacts')) ?? [])
    } catch (cause) {
      showError(cause)
    } finally {
      setLoading(false)
    }
  }, [http])

  /** 分类清单（真源：分类目录表）。 */
  const loadCategories = useCallback(async () => {
    try {
      const list = (await http.get<ArtifactCategory[]>('/api/v1/artifact-categories')) ?? []
      setCategories(list)
      // 默认选第一个分类——「所属分类」是必填的，默认选好省一次操作
      setUploadCategory((prev) => prev || (list[0]?.code ?? ''))
    } catch (cause) {
      showError(cause)
    }
  }, [http])

  useEffect(() => { void load() }, [load])
  useEffect(() => { void loadCategories() }, [loadCategories])

  /** 分类 code → 展示名。 */
  const categoryName = useMemo(() => {
    const map = new Map<string, string>()
    categories.forEach((item) => map.set(item.code, item.name))
    return (code: string) => map.get(code) ?? code
  }, [categories])

  /** 分类 code → 制品数（左栏的计数徽标）。 */
  const counts = useMemo(() => {
    const map: Record<string, number> = {}
    rows.forEach((row) => {
      map[row.category] = (map[row.category] ?? 0) + 1
    })
    return map
  }, [rows])

  /** 下载原始字节。这里**不能走 `http.get`**：后端回的是 `RawBytes`（原始二进制、不套信封），
   *  而 `http.get` 会去 `response.json()` —— 二进制当场解析失败。
   *  故走 `http.downloadRaw`（S-232 P1：把这两处**手写 fetch** 收进 http.ts，
   *  否则前端加可配置后端地址时它们会漏改）。 */
  async function download(row: Artifact) {
    try {
      const blob = await http.downloadRaw(`/api/v1/artifacts/${row.id}/download`)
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

  /**
   * **删除前先看清「谁在用」**（S-234 P6）。
   *
   * <p>此前只有两条路：直接删（删掉后引用它的挡板/引擎包**静默失效**），
   * 或被后端拦下只得到一句「有 N 个在用」——**用户不知道该改哪个**。
   * ⇒ 先查 usages：<b>有引用就把清单摆出来</b>（并给出各引用方的跳转入口），
   * 无引用才让用户确认删除。</p>
   */
  async function prepareDelete(row: Artifact) {
    try {
      const usages = await http.get<UsageGroup[]>(`/api/v1/artifacts/${row.id}/usages`).catch(() => [])
      if (usages.length > 0) {
        // **有引用 ⇒ 直接把清单摆出来**，不问「确定删除吗」（问了也是白问）
        setUsageTarget({ row, usages })
        return
      }
      setConfirmDeleteId(row.id)
    } catch (cause) {
      showError(cause)
    }
  }

  /** 真正删除（确认过「没人用」之后）。 */
  async function doDelete(row: Artifact) {
    try {
      await http.del(`/api/v1/artifacts/${row.id}`)
      message.success('制品已删除')
      await load()
    } catch (cause) {
      showError(cause)
    }
  }

  /** 打开上传弹窗（分类默认选左栏当前选中项）。 */
  function openUpload() {
    setUploadCategory(selected || categories[0]?.code || '')
    setUploadOpen(true)
  }

  async function upload(file: UploadFile) {
    const origin = file.originFileObj
    if (!origin) {
      return
    }
    if (!uploadCategory) {
      message.error('请先选择分类')
      return
    }
    setUploading(true)
    try {
      await http.upload('/api/v1/artifacts', origin as File, { category: uploadCategory })
      message.success(`已上传 ${origin.name}`)
      setUploadOpen(false)
      await load()
    } catch (cause) {
      showError(cause)
    } finally {
      setUploading(false)
    }
  }

  const columns: DataTableColumn<Artifact>[] = [
    {
      title: '名称', dataIndex: 'name', width: 220,
      render: (value: string, row: Artifact) => (
        <Tooltip title={row.filename ? `文件名：${row.filename}` : undefined}>
          <Typography.Text strong>{value}</Typography.Text>
        </Tooltip>
      ),
    },
    {
      title: '分类', dataIndex: 'category', width: 120,
      render: (value: string) => <Tag color="blue">{categoryName(value)}</Tag>,
    },
    {
      title: '版本', dataIndex: 'version', width: 120,
      render: (value?: string) => value || '—',
    },
    {
      title: '说明', dataIndex: 'description', ellipsis: true, minWidth: 160,
      render: (value?: string) => value || '—',
    },
    {
      title: '大小', key: 'size', width: 110,
      render: (_, row) => formatSize(row.sizeBytes),
    },
    {
      title: 'SHA256', dataIndex: 'sha256', width: 180, ellipsis: true,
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
      title: '操作', key: 'actions', width: 150, fixed: 'right' as const, resizable: false, alwaysShow: true,
      render: (_: unknown, row: Artifact) => (
        <Space size={4}>
          <Button type="link" icon={<DownloadOutlined />} onClick={() => void download(row)}>下载</Button>
          {canManage && (
            // **先查「谁在用」，再决定要不要问**（S-234 P6）：
            // 顺序反了的话，用户先点「确定删除」、才被告知不能删——白跑一趟。
            <Popconfirm
              title={`删除制品 ${row.name}？`}
              open={confirmDeleteId === row.id}
              onOpenChange={(open) => { if (!open) setConfirmDeleteId(null) }}
              onConfirm={() => { setConfirmDeleteId(null); void doDelete(row) }}
            >
              <Button type="link" danger icon={<DeleteOutlined />}
                onClick={() => void prepareDelete(row)}>删除</Button>
            </Popconfirm>
          )}
        </Space>
      ),
    },
  ]

  const shown = selected ? rows.filter((row) => row.category === selected) : rows

  return (
    <Card
      title={<PageTitle text="制品库" topic="artifact.list" />}
      styles={{ body: { paddingTop: 12 } }}
    >
      <div style={{ display: 'flex', gap: 8, alignItems: 'flex-start' }}>
        <ArtifactCategories
          categories={categories}
          counts={counts}
          selected={selected}
          onSelect={setSelected}
          onManage={() => setManageOpen(true)}
        />

        <div style={{ flex: 1, minWidth: 0 }}>
          <div style={{
            display: 'flex', alignItems: 'center', gap: 8, marginBottom: 8, flexWrap: 'wrap',
          }}>
            <Typography.Text type="secondary" style={{ fontSize: 12 }}>
              {selected ? `分类「${categoryName(selected)}」` : '全部分类'} · 共 {shown.length} 条
            </Typography.Text>
            <div style={{ flex: 1 }} />
            {canManage && (
              <>
                <Button icon={<SettingOutlined />} onClick={() => setManageOpen(true)}>管理分类</Button>
                <Button type="primary" icon={<PlusOutlined />} onClick={openUpload}>上传制品</Button>
              </>
            )}
          </div>

          <DataTable<Artifact>
            tableKey="artifact.list"
            user={{ hasPermission } as never}
            rowKey="id"
            size="small"
            loading={loading}
            dataSource={shown}
            columns={columns}
            search={{ placeholder: '搜索名称 / 说明', localFields: ['name', 'description'] }}
            pagination={{ pageSize: 20, showSizeChanger: false, showTotal: (total) => `共 ${total} 条` }}
          />
          <Typography.Paragraph type="secondary" style={{ marginTop: 12, marginBottom: 0 }}>
            上传的包会发一个<Typography.Text strong>匿名下载令牌</Typography.Text>，编排命令在目标机上凭它自行拉包（目标机没有平台账号）。
            合法分类由<Typography.Text strong>分类目录</Typography.Text>裁定（左边那一栏，可增删改）；不在清单里的会
            <Typography.Text strong>明确报错</Typography.Text>，
            不再悄悄归到「其它」——放错地方看不出来最难查。
          </Typography.Paragraph>
        </div>
      </div>

      {/* 上传弹窗：选分类 + 选文件，**一个动作**（此前要手动在下拉里选一次分类再点上传） */}
      <Modal
        title="上传制品"
        open={uploadOpen}
        onCancel={() => setUploadOpen(false)}
        footer={null}
        destroyOnClose
      >
        <Space direction="vertical" size={12} style={{ display: 'flex', width: '100%' }}>
          <div>
            <Typography.Text>分类</Typography.Text>
            <Select
              value={uploadCategory}
              onChange={setUploadCategory}
              options={categories.map((item) => ({
                value: item.code,
                label: item.extensions ? `${item.name}（限 ${item.extensions}）` : item.name,
              }))}
              placeholder="选分类"
              style={{ width: '100%', marginTop: 4 }}
              aria-label="上传分类"
            />
          </div>
          <Upload.Dragger
            accept={uploadCategory ? extensionsOf(uploadCategory, categories) : undefined}
            showUploadList={false}
            beforeUpload={(file) => { void upload(file); return false }}
            disabled={uploading || !uploadCategory}
          >
            <p className="ant-upload-text">点击或拖拽文件到此处上传</p>
            <p className="ant-upload-hint">一次上传即登记一条，并生成匿名下载令牌</p>
          </Upload.Dragger>
        </Space>
      </Modal>

      {/* 分类管理 */}
      <ArtifactCategoryModal
        open={manageOpen}
        onClose={() => setManageOpen(false)}
        http={http}
        canManage={canManage}
        categories={categories}
        onChanged={() => { void loadCategories(); void load() }}
      />

      {/* **「正在被谁用」**（S-234 P6）：删除被拦时把清单摆出来——
          只说「有 N 个在用」的话，用户还得自己去别的页面一个个找。
          清单按**引用方种类**分组，每组列出具体是哪一个。 */}
      <Modal
        title={usageTarget ? `「${usageTarget.row.name}」正在被使用` : ''}
        open={usageTarget !== null}
        onCancel={() => setUsageTarget(null)}
        footer={<Button onClick={() => setUsageTarget(null)}>知道了</Button>}
        destroyOnHidden
      >
        <Typography.Paragraph type="secondary" style={{ fontSize: 12 }}>
          这个制品还被下面这些对象引用着，<Typography.Text strong>先解除引用再删</Typography.Text>，
          否则它们下次执行会拉不到包。
        </Typography.Paragraph>
        <Space direction="vertical" size={12} style={{ display: 'flex' }}>
          {(usageTarget?.usages ?? []).map((group) => (
            <div key={group.source}>
              <Typography.Text strong>{group.source}（{group.count}）</Typography.Text>
              <ul style={{ margin: '4px 0 0', paddingLeft: 20 }}>
                {(group.items ?? []).map((item) => (
                  <li key={`${group.source}-${item.id}`}>
                    {item.label || `#${item.id}`}
                    {item.ref ? <Typography.Text type="secondary">（{item.ref}）</Typography.Text> : null}
                  </li>
                ))}
              </ul>
            </div>
          ))}
        </Space>
      </Modal>
    </Card>
  )
}

/** 分类的扩展名白名单 → antd Upload 的 accept 串（空 = 不限）。 */
function extensionsOf(code: string, categories: ArtifactCategory[]): string | undefined {
  const category = categories.find((item) => item.code === code)
  if (!category?.extensions) {
    return undefined
  }
  return category.extensions
    .split(',')
    .map((item) => item.trim())
    .filter(Boolean)
    .map((item) => (item.startsWith('.') ? item : `.${item}`))
    .join(',')
}

/** 字节数格式化（制品大小展示用）。 */
function formatSize(bytes?: number): string {
  if (!bytes || bytes <= 0) {
    return '—'
  }
  const units = ['B', 'KB', 'MB', 'GB']
  let value = bytes
  let unit = 0
  while (value >= 1024 && unit < units.length - 1) {
    value /= 1024
    unit += 1
  }
  return `${value.toFixed(unit === 0 ? 0 : 1)} ${units[unit]}`
}

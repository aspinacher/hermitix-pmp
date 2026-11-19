import { useCallback, useEffect, useState } from 'react'
import {
  Button, Card, Drawer, Empty, Input, Modal, Popconfirm, Segmented, Select, Space, Tag, Typography, message,
} from 'antd'
import { BulbOutlined, DeleteOutlined, PlusOutlined, ReloadOutlined, SettingOutlined } from '@ant-design/icons'
import { MarkdownEditor, MarkdownView, OptionDictEditor, PageTitle, useOptions, showError } from '@hermitix-orbit/plugin-ui'
import type { PluginPageProps } from '@hermitix-orbit/plugin-ui'
import DiagRulesModal from './DiagRulesModal'

/**
 * 项目管理 → **问题分析**（`/diagnosis`，项目级）：把问题线索**汇总到一起**，点「分析」按规则库给出
 * **建议与排查方向**（AWR / 火焰图 / 常见性能问题…）。
 *
 * <p>一个「分析案」= 标题 + 现象 + 一组线索；线索可粘贴文本 / 指标 / 日志 / **AWR 片段** / **火焰图导出**。
 * 分析时把现象 + 全部线索文本聚合，逐条跑规则关键词，命中即回建议（Markdown）。规则由「规则库」维护。</p>
 */
interface DiagCase {
  id: number; title: string; symptom?: string; status: string; tags?: string | null
  creator?: string; clueCount?: number; createTime?: string; updateTime?: string
}
interface Clue { id: number; kind: string; title?: string; content: string; createTime?: string }
interface Matched { ruleId: number; scope: string; name: string; advice?: string; matchedKeywords: string[] }
interface Analysis { clueCount: number; ruleCount: number; matched: Matched[] }

/** 内置默认字典串（用户未自定义时使用；留空即回退到它）。 */
const DEFAULT_STATUSES = 'OPEN:待分析,ANALYZING:分析中,RESOLVED:已解决'
const DEFAULT_CLUE_KINDS = 'TEXT:文本,METRIC:指标,LOG:日志,AWR:AWR,FLAME:火焰图,OTHER:其他'
/** 状态颜色按**内置值**兜底；自定义状态回退到默认色。 */
const STATUS_COLORS: Record<string, string> = { OPEN: 'red', ANALYZING: 'orange', RESOLVED: 'green' }
/** 在选项数组里按值找显示名；找不到就用原始值。 */
function labelOf(options: { value: string; label: string }[], value: string): string {
  return options.find((option) => option.value === value)?.label ?? value
}

export default function DiagBoard({ http, hasPermission, isAdmin }: PluginPageProps) {
  /** 分析案增 / 改 / 删各一个权限点；线索（子资源）与规则库的写仍走模块级 `diag:manage` / 细分码。 */
  const canCreate = hasPermission('diag:create')
  const canEdit = hasPermission('diag:edit')
  const canDelete = hasPermission('diag:delete')
  const canManage = hasPermission('diag:manage')
  const { options: statusOptions, reload: reloadStatuses } = useOptions(http, 'diagnosis.status.options', DEFAULT_STATUSES)
  const { options: clueKindOptions, reload: reloadClueKinds } = useOptions(http, 'diagnosis.clueKind.options', DEFAULT_CLUE_KINDS)
  const [rows, setRows] = useState<DiagCase[]>([])
  const [status, setStatus] = useState('ALL')
  const [keyword, setKeyword] = useState('')
  const [loading, setLoading] = useState(false)
  const [detail, setDetail] = useState<DiagCase | null>(null)
  const [clues, setClues] = useState<Clue[]>([])
  const [analysis, setAnalysis] = useState<Analysis | null>(null)
  const [analyzing, setAnalyzing] = useState(false)
  const [editorOpen, setEditorOpen] = useState(false)
  const [editing, setEditing] = useState<DiagCase | null>(null)
  const [form, setForm] = useState({ title: '', symptom: '', tags: '', status: 'OPEN' })
  const [saving, setSaving] = useState(false)
  const [clueForm, setClueForm] = useState({ kind: 'TEXT', title: '', content: '' })
  const [rulesOpen, setRulesOpen] = useState(false)

  const load = useCallback(async () => {
    setLoading(true)
    try {
      setRows((await http.get<DiagCase[]>('/api/v1/diag-cases', {
        status: status === 'ALL' ? undefined : status, keyword: keyword || undefined,
      })) ?? [])
    } catch (cause) {
      showError(cause)
    } finally {
      setLoading(false)
    }
  }, [http, status, keyword])
  useEffect(() => { void load() }, [load])

  async function openCase(row: DiagCase) {
    try {
      setDetail(await http.get<DiagCase>(`/api/v1/diag-cases/${row.id}`))
      setClues((await http.get<Clue[]>(`/api/v1/diag-cases/${row.id}/clues`)) ?? [])
      setAnalysis(null)
    } catch (cause) {
      showError(cause)
    }
  }

  async function runAnalysis() {
    if (!detail) return
    setAnalyzing(true)
    try {
      setAnalysis(await http.get<Analysis>(`/api/v1/diag-cases/${detail.id}/analysis`))
    } catch (cause) {
      showError(cause)
    } finally {
      setAnalyzing(false)
    }
  }

  function openCreate() {
    setEditing(null)
    setForm({ title: '', symptom: '', tags: '', status: 'OPEN' })
    setEditorOpen(true)
  }

  function openEdit(row: DiagCase) {
    setEditing(row)
    setForm({ title: row.title, symptom: row.symptom ?? '', tags: row.tags ?? '', status: row.status })
    setEditorOpen(true)
  }

  async function submitCase() {
    if (!form.title.trim()) { message.error('请填写标题'); return }
    setSaving(true)
    try {
      const payload = { title: form.title.trim(), symptom: form.symptom, tags: form.tags.trim() || null, status: form.status }
      if (editing) {
        await http.put(`/api/v1/diag-cases/${editing.id}`, payload)
        if (detail?.id === editing.id) setDetail({ ...detail, ...payload })
      } else {
        await http.post('/api/v1/diag-cases', payload)
      }
      message.success('已保存')
      setEditorOpen(false)
      await load()
    } catch (cause) {
      showError(cause)
    } finally {
      setSaving(false)
    }
  }

  async function removeCase(row: DiagCase) {
    try {
      await http.del(`/api/v1/diag-cases/${row.id}`)
      message.success('已删除')
      setDetail(null)
      await load()
    } catch (cause) {
      showError(cause)
    }
  }

  async function addClue() {
    if (!detail || !clueForm.content.trim()) { message.error('线索内容不能为空'); return }
    try {
      await http.post(`/api/v1/diag-cases/${detail.id}/clues`, {
        kind: clueForm.kind, title: clueForm.title.trim() || null, content: clueForm.content,
      })
      setClueForm({ kind: 'TEXT', title: '', content: '' })
      setClues((await http.get<Clue[]>(`/api/v1/diag-cases/${detail.id}/clues`)) ?? [])
      setAnalysis(null)
    } catch (cause) {
      showError(cause)
    }
  }

  async function removeClue(clue: Clue) {
    if (!detail) return
    try {
      await http.del(`/api/v1/diag-cases/${detail.id}/clues/${clue.id}`)
      setClues((await http.get<Clue[]>(`/api/v1/diag-cases/${detail.id}/clues`)) ?? [])
      setAnalysis(null)
    } catch (cause) {
      showError(cause)
    }
  }

  return (
    <Card
      size="small"
      title={<PageTitle text="问题分析" topic="diag.list" />}
      extra={(
        <Space wrap>
          <Segmented value={status} onChange={(value) => setStatus(value as string)}
            options={[{ value: 'ALL', label: '全部' }, ...statusOptions]} />
          <Input.Search placeholder="搜索标题 / 现象" allowClear style={{ width: 200 }}
            onSearch={(value) => setKeyword(value.trim())} />
          <Button icon={<SettingOutlined />} onClick={() => setRulesOpen(true)}>规则库</Button>
          {isAdmin && <OptionDictEditor http={http} configKey="diagnosis.status.options" fallback={DEFAULT_STATUSES} label="诊断状态选项" onSaved={reloadStatuses} />}
          {isAdmin && <OptionDictEditor http={http} configKey="diagnosis.clueKind.options" fallback={DEFAULT_CLUE_KINDS} label="线索类型选项" onSaved={reloadClueKinds} />}
          {canCreate && <Button type="primary" icon={<PlusOutlined />} onClick={openCreate}>新建分析案</Button>}
          <Button icon={<ReloadOutlined />} onClick={() => void load()} loading={loading}>刷新</Button>
        </Space>
      )}
    >
      {rows.length === 0 ? (
        <Empty image={Empty.PRESENTED_IMAGE_SIMPLE} description="还没有分析案——建一个，把线索汇总进来" />
      ) : (
        <Space orientation="vertical" size={8} style={{ display: 'flex' }}>
          {rows.map((row) => (
            <Card key={row.id} size="small" hoverable data-diag-id={row.id} style={{ cursor: 'pointer' }}
              styles={{ body: { padding: 12 } }} onClick={() => void openCase(row)}>
              <Space size={10} wrap style={{ display: 'flex', justifyContent: 'space-between' }}>
                <Space size={8} wrap>
                  <Tag color={STATUS_COLORS[row.status]}>{labelOf(statusOptions, row.status)}</Tag>
                  <Typography.Text strong>{row.title}</Typography.Text>
                  {(row.tags ? row.tags.split(',') : []).filter(Boolean).map((tag) => <Tag key={tag}>{tag}</Tag>)}
                </Space>
                <Space size={12}>
                  <Typography.Text type="secondary" style={{ fontSize: 12 }}>线索 {row.clueCount ?? 0}</Typography.Text>
                  <Typography.Text type="secondary" style={{ fontSize: 12 }}>{row.updateTime ?? ''}</Typography.Text>
                </Space>
              </Space>
            </Card>
          ))}
        </Space>
      )}

      <Drawer
        title={detail ? <Space size={8}><Tag color={STATUS_COLORS[detail.status]}>{labelOf(statusOptions, detail.status)}</Tag>{detail.title}</Space> : ''}
        open={Boolean(detail)} onClose={() => setDetail(null)} width={820}
        extra={detail && (
          <Space>
            <Button type="primary" icon={<BulbOutlined />} data-diag-analyze loading={analyzing} onClick={() => void runAnalysis()}>分析</Button>
            {canEdit && <Button onClick={() => openEdit(detail)}>编辑</Button>}
            {canDelete && (
              <Popconfirm title="删除该分析案？" onConfirm={() => void removeCase(detail)}>
                <Button danger>删除</Button>
              </Popconfirm>
            )}
          </Space>
        )}
      >
        {detail && (
          <Space orientation="vertical" size={14} style={{ display: 'flex' }}>
            {detail.symptom && (
              <div>
                <Typography.Text strong>现象</Typography.Text>
                <Typography.Paragraph style={{ marginBottom: 0, whiteSpace: 'pre-wrap' }}>{detail.symptom}</Typography.Paragraph>
              </div>
            )}

            {/* 分析结果 */}
            {analysis && (
              <Card size="small" title={`分析结果（命中 ${analysis.matched.length} 条规则 / 共 ${analysis.ruleCount} 条）`}
                styles={{ body: { padding: 12 } }}>
                {analysis.matched.length === 0 ? (
                  <Typography.Text type="secondary">
                    没有命中规则——可补充更多线索（如 AWR / 火焰图文本），或在「规则库」里加规则。
                  </Typography.Text>
                ) : (
                  <Space orientation="vertical" size={12} style={{ display: 'flex' }}>
                    {analysis.matched.map((item) => (
                      <div key={item.ruleId}>
                        <Space size={8} wrap style={{ marginBottom: 4 }}>
                          <Tag color="blue">{item.scope}</Tag>
                          <Typography.Text strong>{item.name}</Typography.Text>
                          <Typography.Text type="secondary" style={{ fontSize: 12 }}>
                            命中：{item.matchedKeywords.join(' / ')}
                          </Typography.Text>
                        </Space>
                        <MarkdownView value={item.advice ?? ''} />
                      </div>
                    ))}
                  </Space>
                )}
              </Card>
            )}

            {/* 线索汇总 */}
            <Card size="small" title={`线索（${clues.length}）`} styles={{ body: { padding: 12 } }}>
              <Space orientation="vertical" size={8} style={{ display: 'flex' }}>
                {clues.map((clue) => (
                  <Card key={clue.id} size="small" styles={{ body: { padding: 8 } }}>
                    <Space size={8} style={{ display: 'flex', justifyContent: 'space-between' }}>
                      <Space size={8} wrap>
                        <Tag>{labelOf(clueKindOptions, clue.kind)}</Tag>
                        {clue.title && <Typography.Text strong>{clue.title}</Typography.Text>}
                      </Space>
                      {canManage && (
                        <Button type="text" danger size="small" icon={<DeleteOutlined />} onClick={() => void removeClue(clue)} />
                      )}
                    </Space>
                    <Typography.Paragraph style={{ marginBottom: 0, marginTop: 4, whiteSpace: 'pre-wrap', fontSize: 12 }}
                      ellipsis={{ rows: 6, expandable: true, symbol: '展开' }}>
                      {clue.content}
                    </Typography.Paragraph>
                  </Card>
                ))}
                {canManage && (
                  <Space orientation="vertical" size={6} style={{ display: 'flex', marginTop: 4 }}>
                    <Space size={8}>
                      <Select style={{ width: 110 }} value={clueForm.kind}
                        onChange={(value) => setClueForm((p) => ({ ...p, kind: value }))} options={clueKindOptions} />
                      <Input style={{ width: 320 }} placeholder="线索标题（可选）" value={clueForm.title}
                        onChange={(event) => setClueForm((p) => ({ ...p, title: event.target.value }))} />
                    </Space>
                    <MarkdownEditor value={clueForm.content}
                      onChange={(content) => setClueForm((p) => ({ ...p, content }))} />
                    <Button type="primary" size="small" icon={<PlusOutlined />} onClick={() => void addClue()}>添加线索</Button>
                  </Space>
                )}
              </Space>
            </Card>
          </Space>
        )}
      </Drawer>

      <Modal title={editing ? '编辑分析案' : '新建分析案'} open={editorOpen} onCancel={() => setEditorOpen(false)}
        onOk={() => void submitCase()} confirmLoading={saving} width={640} destroyOnHidden>
        <Space orientation="vertical" size={10} style={{ display: 'flex' }}>
          <Input placeholder="标题（如：登录接口 P99 突增）" value={form.title}
            onChange={(event) => setForm((p) => ({ ...p, title: event.target.value }))} />
          <Space size={10}>
            <Select style={{ width: 140 }} value={form.status}
              onChange={(value) => setForm((p) => ({ ...p, status: value }))}
              options={statusOptions} />
            <Input style={{ width: 360 }} placeholder="标签（逗号分隔）" value={form.tags}
              onChange={(event) => setForm((p) => ({ ...p, tags: event.target.value }))} />
          </Space>
          <MarkdownEditor compact value={form.symptom}
            onChange={(symptom) => setForm((p) => ({ ...p, symptom }))} />
        </Space>
      </Modal>

      <DiagRulesModal http={http} open={rulesOpen}
        canCreate={canCreate} canEdit={canEdit} canDelete={canDelete} onClose={() => setRulesOpen(false)} />
    </Card>
  )
}

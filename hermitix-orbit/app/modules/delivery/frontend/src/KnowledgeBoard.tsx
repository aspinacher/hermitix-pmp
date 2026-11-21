import { useCallback, useEffect, useMemo, useState } from 'react'
import {
  Button, Card, Drawer, Empty, Input, Modal, Popconfirm, Segmented, Select, Space, Tag, Typography, message,
} from 'antd'
import { LikeOutlined, PlusOutlined, PushpinFilled, ReloadOutlined } from '@ant-design/icons'
import { MarkdownEditor, MarkdownView, PageTitle, useOptions, OptionDictEditor, showError } from '@hermitix-orbit/plugin-ui'
import type { PluginPageProps } from '@hermitix-orbit/plugin-ui'

/**
 * 项目管理 → **知识库**（`/knowledge`，项目级）：经验分享 / 踩坑记录 / 最佳实践 / 总结复盘 / FAQ。
 *
 * <p>正文为 **Markdown**（ByteMD 渲染）。条目可打标签、可总结被点赞；置顶恒在最前，
 * 可按「最近更新 / 最热」排序、按类型 / 标签 / 关键词过滤。</p>
 */
interface Entry {
  id: number
  kind: string
  title: string
  content?: string
  tags?: string | null
  author?: string
  pinned?: number
  views?: number
  likes?: number
  liked?: boolean
  createTime?: string
  updateTime?: string
}

const DEFAULT_KINDS = 'EXPERIENCE:经验分享,PITFALL:踩坑记录,BEST_PRACTICE:最佳实践,SUMMARY:总结复盘,FAQ:FAQ'
/** 内置类型 → 标签配色；自定义类型落到兜底色。 */
const KIND_COLOR: Record<string, string> = {
  EXPERIENCE: 'blue',
  PITFALL: 'volcano',
  BEST_PRACTICE: 'green',
  SUMMARY: 'purple',
  FAQ: 'gold',
}
const KIND_DEFAULT_COLOR = 'default'

export default function KnowledgeBoard({ http, hasPermission, isAdmin }: PluginPageProps) {
  const canCreate = hasPermission('knowledge:create')
  const canEdit = hasPermission('knowledge:edit')
  const canDelete = hasPermission('knowledge:delete')
  const { options: kindOptions, reload: reloadKinds } = useOptions(http, 'knowledge.kinds.options', DEFAULT_KINDS)
  const [rows, setRows] = useState<Entry[]>([])
  const [kind, setKind] = useState('ALL')
  const [sort, setSort] = useState<'recent' | 'hot'>('recent')
  const [keyword, setKeyword] = useState('')
  const [loading, setLoading] = useState(false)
  const [detail, setDetail] = useState<Entry | null>(null)
  const [editorOpen, setEditorOpen] = useState(false)
  const [editing, setEditing] = useState<Entry | null>(null)
  const [saving, setSaving] = useState(false)
  const [form, setForm] = useState<{ kind: string; title: string; tags: string; content: string; pinned: boolean }>(
    { kind: 'EXPERIENCE', title: '', tags: '', content: '', pinned: false })

  const load = useCallback(async () => {
    setLoading(true)
    try {
      setRows((await http.get<Entry[]>('/api/v1/knowledge', {
        kind: kind === 'ALL' ? undefined : kind, sort, keyword: keyword || undefined,
      })) ?? [])
    } catch (cause) {
      showError(cause)
    } finally {
      setLoading(false)
    }
  }, [http, kind, sort, keyword])
  useEffect(() => { void load() }, [load])

  const filterOptions = useMemo(() => [{ value: 'ALL', label: '全部' },
    ...kindOptions], [kindOptions])
  const kindLabelMap = useMemo(() => new Map(kindOptions.map((item) => [item.value, item.label])), [kindOptions])

  function openCreate() {
    setEditing(null)
    setForm({ kind: kind === 'ALL' ? 'EXPERIENCE' : kind, title: '', tags: '', content: '', pinned: false })
    setEditorOpen(true)
  }

  function openEdit(entry: Entry) {
    setEditing(entry)
    setForm({ kind: entry.kind, title: entry.title, tags: entry.tags ?? '', content: entry.content ?? '', pinned: entry.pinned === 1 })
    setEditorOpen(true)
  }

  async function submit() {
    if (!form.title.trim()) {
      message.error('请填写标题')
      return
    }
    setSaving(true)
    try {
      const payload = { kind: form.kind, title: form.title.trim(), tags: form.tags.trim() || null,
        content: form.content, pinned: form.pinned }
      if (editing) {
        await http.put(`/api/v1/knowledge/${editing.id}`, payload)
      } else {
        await http.post('/api/v1/knowledge', payload)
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

  async function openDetail(entry: Entry) {
    try {
      setDetail(await http.get<Entry>(`/api/v1/knowledge/${entry.id}`))
    } catch (cause) {
      showError(cause)
    }
  }

  async function like(entry: Entry) {
    try {
      const res = await http.post<{ liked: boolean; likes: number }>(`/api/v1/knowledge/${entry.id}/like`, {})
      setDetail((prev) => prev ? { ...prev, liked: res?.liked, likes: res?.likes } : prev)
      await load()
    } catch (cause) {
      showError(cause)
    }
  }

  async function remove(entry: Entry) {
    try {
      await http.del(`/api/v1/knowledge/${entry.id}`)
      message.success('已删除')
      setDetail(null)
      await load()
    } catch (cause) {
      showError(cause)
    }
  }

  return (
    <Card
      size="small"
      title={<PageTitle text="知识库" topic="knowledge.list" />}
      extra={(
        <Space wrap>
          <Segmented value={kind} onChange={(value) => setKind(value as string)} options={filterOptions} />
          <Segmented value={sort} onChange={(value) => setSort(value as 'recent' | 'hot')}
            options={[{ value: 'recent', label: '最近' }, { value: 'hot', label: '最热' }]} />
          <Input.Search placeholder="搜索标题 / 正文 / 标签" allowClear style={{ width: 220 }}
            onSearch={(value) => setKeyword(value.trim())} />
          {canCreate && <Button type="primary" icon={<PlusOutlined />} onClick={openCreate}>新建</Button>}
          <Button icon={<ReloadOutlined />} onClick={() => void load()} loading={loading}>刷新</Button>
          {isAdmin && <OptionDictEditor http={http} configKey="knowledge.kinds.options" fallback={DEFAULT_KINDS} label="知识库类型选项" onSaved={reloadKinds} />}
        </Space>
      )}
    >
      {rows.length === 0 ? (
        <Empty image={Empty.PRESENTED_IMAGE_SIMPLE} description="还没有内容——把踩过的坑、总结的经验写下来吧" />
      ) : (
        <Space orientation="vertical" size={8} style={{ display: 'flex' }}>
          {rows.map((entry) => {
            return (
              <Card key={entry.id} size="small" hoverable data-knowledge-id={entry.id} style={{ cursor: 'pointer' }}
                styles={{ body: { padding: 12 } }} onClick={() => void openDetail(entry)}>
                <Space orientation="vertical" size={4} style={{ display: 'flex' }}>
                  <Space size={8} wrap>
                    {entry.pinned === 1 && <PushpinFilled style={{ color: '#faad14' }} />}
                    <Tag color={KIND_COLOR[entry.kind] ?? KIND_DEFAULT_COLOR}>{kindLabelMap.get(entry.kind) ?? entry.kind}</Tag>
                    <Typography.Text strong>{entry.title}</Typography.Text>
                  </Space>
                  <Space size={6} wrap>
                    {(entry.tags ? entry.tags.split(',') : []).filter(Boolean).map((tag) => (
                      <Tag key={tag}>{tag}</Tag>
                    ))}
                  </Space>
                  <Space size={12}>
                    <Typography.Text type="secondary" style={{ fontSize: 12 }}>{entry.author ?? '—'}</Typography.Text>
                    <Typography.Text type="secondary" style={{ fontSize: 12 }}>浏览 {entry.views ?? 0}</Typography.Text>
                    <Typography.Text type="secondary" style={{ fontSize: 12 }}>
                      <LikeOutlined /> {entry.likes ?? 0}
                    </Typography.Text>
                    <Typography.Text type="secondary" style={{ fontSize: 12 }}>{entry.updateTime ?? ''}</Typography.Text>
                  </Space>
                </Space>
              </Card>
            )
          })}
        </Space>
      )}

      <Drawer
        title={detail ? <Space size={8}><Tag color={KIND_COLOR[detail.kind] ?? KIND_DEFAULT_COLOR}>{kindLabelMap.get(detail.kind) ?? detail.kind}</Tag>{detail.title}</Space> : ''}
        open={Boolean(detail)} onClose={() => setDetail(null)} width={760}
        extra={detail && (
          <Space>
            <Button icon={<LikeOutlined />} type={detail.liked ? 'primary' : 'default'} onClick={() => void like(detail)}>
              赞 {detail.likes ?? 0}
            </Button>
            {canEdit && <Button onClick={() => { openEdit(detail); setDetail(null) }}>编辑</Button>}
            {canDelete && (
              <Popconfirm title="删除该条目？" onConfirm={() => void remove(detail)}>
                <Button danger>删除</Button>
              </Popconfirm>
            )}
          </Space>
        )}
      >
        {detail && (
          <div>
            <Space size={12} style={{ marginBottom: 12 }} wrap>
              <Typography.Text type="secondary" style={{ fontSize: 12 }}>作者：{detail.author ?? '—'}</Typography.Text>
              <Typography.Text type="secondary" style={{ fontSize: 12 }}>浏览 {detail.views ?? 0}</Typography.Text>
              {(detail.tags ? detail.tags.split(',') : []).filter(Boolean).map((tag) => <Tag key={tag}>{tag}</Tag>)}
            </Space>
            <MarkdownView value={detail.content ?? ''} />
          </div>
        )}
      </Drawer>

      <Modal
        title={editing ? '编辑条目' : '新建条目'} open={editorOpen} onCancel={() => setEditorOpen(false)}
        onOk={() => void submit()} confirmLoading={saving} width={960} destroyOnHidden
      >
        <Space orientation="vertical" size={10} style={{ display: 'flex' }}>
          <Space size={10} wrap>
            <Select style={{ width: 150 }} value={form.kind}
              onChange={(value) => setForm((prev) => ({ ...prev, kind: value }))}
              options={kindOptions} />
            <Input style={{ width: 360 }} placeholder="标题" value={form.title}
              onChange={(event) => setForm((prev) => ({ ...prev, title: event.target.value }))} />
            <Input style={{ width: 220 }} placeholder="标签（逗号分隔）" value={form.tags}
              onChange={(event) => setForm((prev) => ({ ...prev, tags: event.target.value }))} />
            {(canCreate || canEdit) && (
              <Button type={form.pinned ? 'primary' : 'default'} icon={<PushpinFilled />}
                onClick={() => setForm((prev) => ({ ...prev, pinned: !prev.pinned }))}>
                {form.pinned ? '已置顶' : '置顶'}
              </Button>
            )}
          </Space>
          <MarkdownEditor value={form.content}
            onChange={(value) => setForm((prev) => ({ ...prev, content: value ?? '' }))} />
        </Space>
      </Modal>
    </Card>
  )
}

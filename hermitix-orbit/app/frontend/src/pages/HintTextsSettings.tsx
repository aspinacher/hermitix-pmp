import { useCallback, useEffect, useMemo, useState } from 'react'
import {
  Button, Card, Drawer, Input, Popconfirm, Select, Space, Switch, Table, Tag, Tooltip, Typography, message,
} from 'antd'
import { DownloadOutlined, EditOutlined, UndoOutlined } from '@ant-design/icons'
import { CONCEPTS, removeTextOverride, setTextOverride, showError } from '@hermitix-orbit/plugin-ui'
import { http } from '../api/http'
import { SUPPORTED_LANGUAGES, useLocale } from '../locale/LocaleContext'

/**
 * **提示文本配置**（S-129，22 册 §三；仅平台管理员）：管理员把界面提示语换成自己的话。
 *
 * <p>键留代码（CONCEPTS 概念提示目录；S-87-P2 后并 zh-CN.json 键目录），覆盖值进数据
 * （`sys_text_override`）：按页面（域前缀）/ 类别（键尾词汇）/ 语言 / 关键词检索，逐条编辑、
 * 恢复默认、导出备份。保存即落库 + **本会话覆盖 store 直更**（正在看的页面立即换文案）；
 * 其他会话路由切换时经 bundle revalidate 惰性生效。</p>
 *
 * <p>孤儿覆盖（键已从代码目录删除）灰显列出，可清理——后端无键目录副本、不做存在性校验
 * （22 册 §二），对账在此页完成。</p>
 */
interface OverrideItem {
  key: string
  locale: string
  value: string
  updatedBy?: string
  updatedAt?: string
}

/** 合成列表的一行：键目录（内置）∪ 覆盖行（左连，孤儿灰显）。 */
interface HintRow {
  key: string
  builtin?: string
  /** 有覆盖无键（孤儿）：键已删、覆盖还压着，可清理 */
  orphan: boolean
  /** 筛选语言的覆盖行（无则 undefined） */
  override?: OverrideItem
  /** 任意语言有覆盖 */
  anyOverride: boolean
  /** 已覆盖的语言清单（状态列展示） */
  locales: string[]
}

/** 类别 = 键尾固定词汇（22 册 §二：键即元数据，不另设登记表）。 */
const CATEGORIES = ['概念提示', '字段说明', '页头描述', '空态'] as const

function categoryOf(key: string): string {
  if (key.endsWith('.hint')) return '字段说明'
  if (key.endsWith('.desc')) return '页头描述'
  if (key.endsWith('.empty')) return '空态'
  return '概念提示'
}

/** 「页面」维度 = 键的首段（域）。 */
function domainOf(key: string): string {
  return key.split('.')[0] ?? key
}

const BUILTIN_LABEL = '（无内置值：孤儿覆盖）'

export default function HintTextsSettings() {
  const { language } = useLocale()
  const [items, setItems] = useState<OverrideItem[]>([])
  const [loading, setLoading] = useState(true)
  // 筛选条（22 册 §三线框）：页面 / 类别 / 语言（默认当前）/ 关键词 / 仅看已覆盖
  const [domain, setDomain] = useState<string>('')
  const [category, setCategory] = useState<string>('')
  const [viewLocale, setViewLocale] = useState<string>(language)
  const [keyword, setKeyword] = useState('')
  const [onlyOverridden, setOnlyOverridden] = useState(false)
  // 编辑抽屉
  const [editing, setEditing] = useState<{ key: string; builtin?: string; locale: string; value: string } | null>(null)
  const [saving, setSaving] = useState(false)

  const load = useCallback(async () => {
    setLoading(true)
    try {
      const data = await http.get<{ items: OverrideItem[] }>('/api/v1/system/hint-texts')
      setItems(data?.items ?? [])
    } catch (cause) {
      showError(cause)
    } finally {
      setLoading(false)
    }
  }, [])

  useEffect(() => { void load() }, [load])

  /** 键目录 ∪ 覆盖行 → 合成列表（22 册 §三交互流：左连，孤儿 = 有覆盖无键）。 */
  const rows = useMemo<HintRow[]>(() => {
    const byKey = new Map<string, OverrideItem[]>()
    for (const item of items) {
      const list = byKey.get(item.key) ?? []
      list.push(item)
      byKey.set(item.key, list)
    }
    const keys = new Set<string>([...Object.keys(CONCEPTS), ...byKey.keys()])
    const merged: HintRow[] = []
    for (const key of keys) {
      const list = byKey.get(key) ?? []
      const override = list.find((item) => item.locale === viewLocale)
      merged.push({
        key,
        builtin: CONCEPTS[key],
        orphan: !CONCEPTS[key],
        override,
        anyOverride: list.length > 0,
        locales: list.map((item) => item.locale),
      })
    }
    return merged.sort((a, b) => a.key.localeCompare(b.key))
  }, [items, viewLocale])

  const domainOptions = useMemo(
    () => [...new Set(rows.map((row) => domainOf(row.key)))].sort().map((d) => ({ value: d, label: d })),
    [rows],
  )

  /** 检索（22 册 §三：页面 / 类别 / 关键词 / 仅看已覆盖；语言决定覆盖列取哪行）。 */
  const filtered = useMemo(() => rows.filter((row) => {
    if (domain && domainOf(row.key) !== domain) return false
    if (category && categoryOf(row.key) !== category) return false
    if (onlyOverridden && !row.anyOverride) return false
    if (keyword) {
      const needle = keyword.toLowerCase()
      const overrideText = row.override?.value ?? ''
      const hit = row.key.toLowerCase().includes(needle)
        || (row.builtin ?? '').toLowerCase().includes(needle)
        || overrideText.toLowerCase().includes(needle)
        || (row.locales.length > 0 && !overrideText)
      if (!hit) return false
    }
    return true
  }), [rows, domain, category, onlyOverridden, keyword])

  function openEditor(row: HintRow) {
    setEditing({
      key: row.key,
      builtin: row.builtin,
      locale: viewLocale,
      value: row.override?.value ?? '',
    })
  }

  /** 保存：行级落库 + 本会话覆盖 store 直更（正在看的页面立即换文案，22 册 §三）。 */
  async function save() {
    if (!editing) return
    const value = editing.value.trim()
    if (!value) {
      message.warning('覆盖文案不能为空（恢复默认请用「恢复默认」）')
      return
    }
    setSaving(true)
    try {
      const updated = await http.put<OverrideItem>(
        `/api/v1/system/hint-texts/${encodeURIComponent(editing.key)}`,
        { locale: editing.locale, value },
      )
      setTextOverride(editing.key, editing.locale, value)
      setEditing(null)
      message.success(`已保存（${editing.key} × ${updated?.locale ?? editing.locale}），本会话即时生效`)
      await load()
    } catch (cause) {
      showError(cause)
    } finally {
      setSaving(false)
    }
  }

  /** 恢复默认 = 删覆盖行（22 册 §五：带 locale 精确删）；回落内置值。 */
  async function restore(row: HintRow) {
    try {
      await http.del(`/api/v1/system/hint-texts/${encodeURIComponent(row.key)}?locale=${encodeURIComponent(viewLocale)}`)
      removeTextOverride(row.key, viewLocale)
      message.success(`已恢复默认（${row.key} × ${viewLocale}）`)
      await load()
    } catch (cause) {
      showError(cause)
    }
  }

  /** 导出：全部覆盖行 + 时间戳（JSON 备份 / 评审物，22 册 §二「本期只出不进」）。 */
  async function exportAll() {
    try {
      const data = await http.get<{ rows: OverrideItem[]; exportedAt: string }>('/api/v1/system/hint-texts/export')
      const blob = new Blob([JSON.stringify(data, null, 2)], { type: 'application/json' })
      const url = URL.createObjectURL(blob)
      const anchor = document.createElement('a')
      anchor.href = url
      anchor.download = `hint-texts-${(data.exportedAt ?? '').slice(0, 10) || 'export'}.json`
      anchor.click()
      URL.revokeObjectURL(url)
    } catch (cause) {
      showError(cause)
    }
  }

  const overriddenCount = rows.filter((row) => row.anyOverride).length

  return (
    <Card
      title="提示文本"
      extra={(
        <Space>
          <Typography.Text type="secondary" style={{ fontSize: 12 }}>
            已覆盖 {overriddenCount} / {rows.length} 键
          </Typography.Text>
          <Button icon={<DownloadOutlined />} onClick={() => void exportAll()}>导出</Button>
          <Button onClick={() => void load()}>刷新</Button>
        </Space>
      )}
    >
      <Typography.Paragraph type="secondary" style={{ fontSize: 12 }}>
        键留代码、覆盖值进数据：这里逐条覆盖界面提示语（概念提示 / 字段说明等），保存后本会话即时生效，
        其他会话切换路由后生效。「恢复默认」删除覆盖行、回落内置文案；孤儿覆盖（键已从代码删除）灰显，可清理。
      </Typography.Paragraph>
      <Space wrap style={{ marginBottom: 12 }}>
        <Select
          allowClear
          placeholder="页面（域）"
          style={{ width: 170 }}
          value={domain || undefined}
          onChange={(value) => setDomain(value ?? '')}
          options={domainOptions}
        />
        <Select
          allowClear
          placeholder="类别"
          style={{ width: 130 }}
          value={category || undefined}
          onChange={(value) => setCategory(value ?? '')}
          options={CATEGORIES.map((c) => ({ value: c, label: c }))}
        />
        <Select
          style={{ width: 140 }}
          value={viewLocale}
          onChange={(value) => setViewLocale(value)}
          options={SUPPORTED_LANGUAGES.map((l) => ({ value: l.code, label: l.label }))}
        />
        <Input.Search
          allowClear
          placeholder="键 / 默认 / 覆盖 值检索"
          style={{ width: 240 }}
          value={keyword}
          onChange={(event) => setKeyword(event.target.value)}
        />
        <Space>
          <Typography.Text style={{ fontSize: 12 }}>仅看已覆盖</Typography.Text>
          <Switch size="small" checked={onlyOverridden} onChange={setOnlyOverridden} />
        </Space>
      </Space>
      <Table<HintRow>
        size="small"
        rowKey="key"
        loading={loading}
        dataSource={filtered}
        pagination={{ pageSize: 20, showSizeChanger: false, showTotal: (total) => `共 ${total} 键` }}
        rowClassName={(row) => (row.orphan ? 'hint-texts-orphan-row' : '')}
        columns={[
          {
            title: '键',
            dataIndex: 'key',
            width: 240,
            render: (_: unknown, row: HintRow) => (
              <Tooltip title={row.key}>
                <Typography.Text code style={row.orphan ? { textDecoration: 'line-through' } : undefined}>
                  {row.key}
                </Typography.Text>
              </Tooltip>
            ),
          },
          { title: '页面', width: 120, render: (_: unknown, row: HintRow) => domainOf(row.key) },
          { title: '类别', width: 100, render: (_: unknown, row: HintRow) => categoryOf(row.key) },
          {
            title: '内置默认',
            dataIndex: 'builtin',
            ellipsis: { showTitle: false },
            render: (_: unknown, row: HintRow) => (
              <Tooltip title={row.builtin ?? BUILTIN_LABEL} placement="topLeft">
                <Typography.Text type={row.builtin ? undefined : 'secondary'} delete={row.orphan} style={{ fontSize: 12 }}>
                  {row.builtin ?? BUILTIN_LABEL}
                </Typography.Text>
              </Tooltip>
            ),
          },
          {
            title: `覆盖值（${viewLocale}）`,
            ellipsis: { showTitle: false },
            render: (_: unknown, row: HintRow) => (
              <Tooltip title={row.override?.value ?? ''} placement="topLeft">
                <Typography.Text style={{ fontSize: 12 }}>{row.override?.value ?? ''}</Typography.Text>
              </Tooltip>
            ),
          },
          {
            title: '状态',
            width: 190,
            render: (_: unknown, row: HintRow) => {
              if (row.orphan) {
                return <Tag color="default">孤儿 · 键已删</Tag>
              }
              if (row.override) {
                return (
                  <Tooltip title={`${row.override.updatedBy ?? '—'} · ${row.override.updatedAt ?? '—'}`}>
                    <Tag color="green">已覆盖</Tag>
                  </Tooltip>
                )
              }
              if (row.anyOverride) {
                return <Tag color="blue">已覆盖（{row.locales.join(' / ')}）</Tag>
              }
              return <Typography.Text type="secondary" style={{ fontSize: 12 }}>未覆盖</Typography.Text>
            },
          },
          {
            title: '操作',
            width: 170,
            render: (_: unknown, row: HintRow) => (
              <Space>
                <Button size="small" icon={<EditOutlined />} onClick={() => openEditor(row)}>编辑</Button>
                {row.anyOverride && (
                  <Popconfirm
                    title="恢复默认？"
                    description={`删除 ${row.key} × ${viewLocale} 的覆盖行，回落内置文案。`}
                    onConfirm={() => void restore(row)}
                  >
                    <Button size="small" icon={<UndoOutlined />}>恢复默认</Button>
                  </Popconfirm>
                )}
              </Space>
            ),
          },
        ]}
      />
      <Drawer
        title="编辑提示文本"
        width={520}
        open={editing !== null}
        onClose={() => setEditing(null)}
        destroyOnHidden
      >
        {editing && (
          <Space orientation="vertical" size={16} style={{ display: 'flex' }}>
            <div>
              <Typography.Text type="secondary" style={{ fontSize: 12 }}>键（只读）</Typography.Text>
              <div><Typography.Text code copyable>{editing.key}</Typography.Text></div>
            </div>
            <div>
              <Typography.Text type="secondary" style={{ fontSize: 12 }}>内置默认（只读对照）</Typography.Text>
              <Input.TextArea value={editing.builtin ?? BUILTIN_LABEL} rows={3} readOnly disabled />
            </div>
            <div>
              <Typography.Text type="secondary" style={{ fontSize: 12 }}>作用语言</Typography.Text>
              <div>
                <Select
                  style={{ width: 200 }}
                  value={editing.locale}
                  onChange={(value) => setEditing({ ...editing, locale: value })}
                  options={SUPPORTED_LANGUAGES.map((l) => ({ value: l.code, label: l.label }))}
                />
              </div>
            </div>
            <div>
              <Typography.Text type="secondary" style={{ fontSize: 12 }}>
                覆盖文案（纯文本，≤5000 字；空串禁存，恢复默认走「恢复默认」）
              </Typography.Text>
              <Input.TextArea
                value={editing.value}
                rows={6}
                maxLength={5000}
                showCount
                placeholder="留空不可保存；恢复默认请在列表行点「恢复默认」"
                onChange={(event) => setEditing({ ...editing, value: event.target.value })}
              />
            </div>
            <Space>
              <Button type="primary" loading={saving} disabled={editing.value.trim() === ''} onClick={() => void save()}>
                保存
              </Button>
              <Button onClick={() => setEditing(null)}>取消</Button>
            </Space>
          </Space>
        )}
      </Drawer>
    </Card>
  )
}

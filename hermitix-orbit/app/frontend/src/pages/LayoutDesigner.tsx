import { useCallback, useEffect, useMemo, useState, type ReactNode } from 'react'
import {
  Alert, Badge, Button, Card, Col, Divider, Empty, Input, InputNumber, List, Modal, Row, Select,
  Space, Steps, Switch, Table, Tag, Tooltip, Typography, Upload, message,
} from 'antd'
import {
  AppstoreOutlined, ArrowDownOutlined, ArrowUpOutlined, CopyOutlined, DeleteOutlined,
  DownloadOutlined, DragOutlined, EditOutlined, EyeOutlined, LayoutOutlined, PlusOutlined,
  QuestionCircleOutlined, SaveOutlined, SearchOutlined, StarOutlined, UnorderedListOutlined,
  UploadOutlined,
} from '@ant-design/icons'
import { http } from '../api/http'
import { showError } from '@hermitix-orbit/plugin-ui'
import { useProject } from '../project/ProjectContext'
import {
  parsePayload,
  resolveLayout,
  type ResolveWarning,
} from '../layout/layoutModel'
import {
  addGroup, addItem, addTopItem, collectKeys, moveItem, moveItemToGroup,
  moveTopItem, patchItem, patchTopItem, removeGroup, removeItem, removeTopItem,
  renameGroup, topItems,
} from '../layout/layoutEditor'
import type {
  LayoutCatalogItem,
  LayoutGroup,
  LayoutItem,
  LayoutPayload,
  LayoutScheme,
} from '../api/types'

/**
 * **布局设计器**（S-58 / 09_布局配置.md §二）：**自己设计布局，改好存成一套「布局方案」**。
 *
 * <p>页面按**四步**组织（S-84 可理解性优化），每一步对应界面上一个明确的区：
 * ① 选方案 / 新建（顶栏方案栏）→ ② 挑入口（左「可用入口」，可搜索、点一下就加）→
 * ③ 摆位置（中「画布」，顶栏 / 左栏两区分明）→ ④ 保存 → 设为生效。</p>
 *
 * <p><b>为什么这么摆</b>：此前左栏是「每个分组一个下拉」、画布只列条目、方案表在页面底部——
 * 用户看不出「从哪开始、改的是哪套、改完长什么样」。现在：目标分组**显式选一次**
 * （「加到」选择器），画布画成**外壳的样子**（顶栏条 + 左栏列），并给「预览」按钮
 * 直接看渲染结果。</p>
 *
 * <p>保存分四档（09 §三）：**平台 / 角色 / 项目 / 个人**，生效优先级
 * {@code USER > PROJECT > ROLE > PLATFORM}。平台档与角色档要管理员，项目档要项目维护者，
 * 个人档仅本人。出厂预置方案不可直接改，要改先「复制一份」。</p>
 */
export default function LayoutDesigner() {
  const { workType } = useProject()
  const [catalog, setCatalog] = useState<LayoutCatalogItem[]>([])
  const [schemes, setSchemes] = useState<LayoutScheme[]>([])
  const [activeId, setActiveId] = useState<number | null>(null)
  /** 当前编辑中的编排（未保存） */
  const [payload, setPayload] = useState<LayoutPayload>({})
  const [schemeName, setSchemeName] = useState('')
  const [scope, setScope] = useState('USER')
  /** ROLE / PROJECT 档的归属标识（角色 code / 项目 id）；PLATFORM 与 USER 档不需要 */
  const [owner, setOwner] = useState<string>('')
  const [warnings, setWarnings] = useState<ResolveWarning[]>([])
  const [saving, setSaving] = useState(false)
  const [dirty, setDirty] = useState(false)
  /** 选中的条目 key（右侧属性面板编辑它） */
  const [selectedKey, setSelectedKey] = useState<string | null>(null)
  /** 选中的条目所在位置：'top' 或 分组下标 */
  const [selectedAt, setSelectedAt] = useState<{ region: 'top' | 'sider'; group?: number; index?: number } | null>(null)
  /** 可用入口的**目标位置**：'top'（顶栏）或 `group:<下标>`（左栏某分组） */
  const [target, setTarget] = useState<string>('top')
  const [paletteKeyword, setPaletteKeyword] = useState('')
  const [previewOpen, setPreviewOpen] = useState(false)
  const [manageOpen, setManageOpen] = useState(false)
  /** 画布上**正在重命名**的条目 key（点铅笔进入，回车/失焦提交） */
  const [renaming, setRenaming] = useState<string | null>(null)

  const loadCatalog = useCallback(async () => {
    try {
      setCatalog((await http.get<LayoutCatalogItem[]>('/api/v1/layout/catalog')) ?? [])
    } catch (cause) {
      showError(cause)
    }
  }, [])

  const loadSchemes = useCallback(async () => {
    try {
      setSchemes((await http.get<LayoutScheme[]>('/api/v1/layout/schemes')) ?? [])
    } catch (cause) {
      showError(cause)
    }
  }, [])

  useEffect(() => {
    void loadCatalog()
    void loadSchemes()
  }, [loadCatalog, loadSchemes])

  /**
   * **进门就有内容**：没有正在编辑的方案时，自动打开**当前生效的那一套**——
   * 此前进设计器是空画布，用户看不出「我现在改的是哪套、平台长什么样」（S-84 可理解性）。
   * 生效方案取不到时退回列表第一套；一套都没有就保持空白并提示新建。
   */
  useEffect(() => {
    if (activeId !== null || schemes.length === 0) {
      return
    }
    let cancelled = false
    http
      .get<LayoutScheme>('/api/v1/layout/active')
      .then((active) => {
        if (!cancelled && active?.id) {
          void openScheme(active.id)
        }
      })
      .catch(() => {
        if (!cancelled) {
          const fallback = schemes[0]?.id
          if (fallback) {
            void openScheme(fallback)
          }
        }
      })
    return () => { cancelled = true }
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [schemes.length])

  /** 打开一套方案到编辑器 */
  const openScheme = useCallback(async (id: number) => {
    try {
      const scheme = await http.get<LayoutScheme>(`/api/v1/layout/schemes/${id}`)
      setActiveId(id)
      setSchemeName(scheme.name)
      setScope(scheme.scope ?? 'USER')
      setOwner(scheme.owner ?? '')
      setPayload(parsePayload(scheme.payload))
      setSelectedKey(null)
      setSelectedAt(null)
      setTarget('top')
      setDirty(false)
    } catch (cause) {
      showError(cause)
    }
  }, [])

  /** 画布用的解析结果（与线上外壳同一套，含当前工作类型——「当前类型」宏组随它展开） */
  const resolved = useMemo(() => resolveLayout(payload, catalog, workType), [payload, catalog, workType])
  useEffect(() => {
    setWarnings(resolved.warnings)
  }, [resolved])

  const groups = payload.regions?.sider?.groups ?? []
  const tops = topItems(payload)

  /** 可用入口里**还没被编排**的（左栏入口面板按此列出，避免重复加） */
  const usedKeys = useMemo(() => collectKeys(payload), [payload])
  const unusedCatalog = useMemo(
    () => catalog.filter((item) => !usedKeys.has(item.key)),
    [catalog, usedKeys],
  )
  const paletteRows = useMemo(() => {
    const keyword = paletteKeyword.trim().toLowerCase()
    if (!keyword) {
      return unusedCatalog
    }
    return unusedCatalog.filter((item) => `${item.label} ${item.key}`.toLowerCase().includes(keyword))
  }, [unusedCatalog, paletteKeyword])

  /** 宿主内置的交互元素（工作空间切换器 / 搜索）——只能加到**顶栏**，不是菜单 */
  const builtins = useMemo<LayoutItem[]>(() => [
    { key: 'workspace', label: '工作空间切换器', builtin: true },
    { key: 'search', label: '搜菜单按钮', builtin: true },
  ], [])
  const unusedBuiltins = useMemo(
    () => builtins.filter((item) => !usedKeys.has(item.key)),
    [builtins, usedKeys],
  )

  const targetOptions = useMemo(() => [
    { value: 'top', label: '顶栏' },
    ...groups.map((group, index) => ({ value: `group:${index}`, label: `左栏 › ${group.title}` })),
  ], [groups])

  /** 目标分组可能因删组而失效 → 回落到顶栏（不静默加到别处） */
  useEffect(() => {
    if (target.startsWith('group:')) {
      const index = Number(target.slice('group:'.length))
      if (!Number.isInteger(index) || index >= groups.length) {
        setTarget('top')
      }
    }
  }, [target, groups.length])

  // ---------- 编排操作 ----------

  const updatePayload = useCallback((next: LayoutPayload) => {
    setPayload(next)
    setDirty(true)
  }, [])

  /** 改左栏设置（宽度 / 可折叠 / 初始收起）——设置面板用，省得每处手写嵌套展开 */
  const patchSider = useCallback((patch: { width?: number; collapsible?: boolean; defaultCollapsed?: boolean }) => {
    updatePayload({
      ...payload,
      regions: { ...payload.regions, sider: { ...(payload.regions?.sider ?? {}), ...patch } },
    })
  }, [payload, updatePayload])

  /** 改交互设置（密度 / 折叠悬停展开 / 分栏） */
  const patchInteractions = useCallback((patch: { density?: string; hoverPeek?: boolean; splitView?: boolean }) => {
    updatePayload({ ...payload, interactions: { ...(payload.interactions ?? {}), ...patch } })
  }, [payload, updatePayload])

  /** 加一个入口到**选定的目标位置**（面板里点条目即调用） */
  const addToTarget = useCallback((entry: { key: string; label: string; builtin?: boolean }) => {
    if (target === 'top') {
      updatePayload(addTopItem(payload, { key: entry.key, label: entry.label, builtin: entry.builtin }))
      return
    }
    const index = Number(target.slice('group:'.length))
    if (!Number.isInteger(index) || index >= groups.length) {
      updatePayload(addTopItem(payload, { key: entry.key, label: entry.label }))
      return
    }
    updatePayload(addItem(payload, index, { key: entry.key, label: entry.label }))
  }, [payload, target, groups.length, updatePayload])

  /** 选中一个条目（属性面板据此编辑它） */
  const select = useCallback((key: string, at: { region: 'top' | 'sider'; group?: number; index?: number }) => {
    setSelectedKey(key)
    setSelectedAt(at)
  }, [])

  /** 改选中的条目 */
  const patchSelected = useCallback((patch: Partial<LayoutItem>) => {
    if (!selectedAt) {
      return
    }
    if (selectedAt.region === 'top') {
      updatePayload(patchTopItem(payload, selectedAt.index ?? 0, patch))
      return
    }
    updatePayload(patchItem(payload, selectedAt.group ?? 0, selectedAt.index ?? 0, patch))
  }, [payload, selectedAt, updatePayload])

  /**
   * **画布内直接重命名**（S-84）：改的是**这套方案里**的显示文案——平台菜单本身不动
   * （全局改名是「菜单配置」的事）。空文案＝取消，不改。
   */
  const commitRename = useCallback((value: string, index: number, region: 'top' | 'sider', groupIndex?: number) => {
    setRenaming(null)
    const label = value.trim()
    if (!label) {
      return
    }
    updatePayload(region === 'top'
      ? patchTopItem(payload, index, { label })
      : patchItem(payload, groupIndex ?? 0, index, { label }))
  }, [payload, updatePayload])

  /** 把条目移到另一个分组（跨组归位） */
  const relocate = useCallback((toGroup: number) => {
    if (!selectedAt || selectedAt.region !== 'sider') {
      return
    }
    const from = selectedAt.group ?? 0
    if (from === toGroup) {
      return
    }
    updatePayload(moveItemToGroup(payload, from, selectedAt.index ?? 0, toGroup))
    setSelectedAt({ region: 'sider', group: toGroup, index: groups[toGroup]?.items?.length ?? 0 })
  }, [payload, selectedAt, groups, updatePayload])

  /** 删掉选中的条目 */
  const removeSelected = useCallback(() => {
    if (!selectedAt) {
      return
    }
    if (selectedAt.region === 'top') {
      updatePayload(removeTopItem(payload, selectedAt.index ?? 0))
    } else {
      updatePayload(removeItem(payload, selectedAt.group ?? 0, selectedAt.index ?? 0))
    }
    setSelectedKey(null)
    setSelectedAt(null)
  }, [payload, selectedAt, updatePayload])

  /** 选中的条目（从解析结果里取，带补齐后的文案/路径） */
  const selected = useMemo(() => {
    if (!selectedKey) {
      return null
    }
    const all = [...resolved.layout.top, ...resolved.layout.sider.groups.flatMap((group) => group.items)]
    const walk = (items: typeof all): typeof all[number] | undefined => {
      for (const item of items) {
        if (item.key === selectedKey) {
          return item
        }
        if (item.children) {
          const hit = walk(item.children)
          if (hit) {
            return hit
          }
        }
      }
      return undefined
    }
    return walk(all)
  }, [selectedKey, resolved.layout])

  /** 选中条目在 **payload 原始条目**里的 hidden（解析结果不保留 hidden——显示开关读原始编排） */
  const selectedHidden = useMemo(() => {
    if (!selectedAt) {
      return false
    }
    if (selectedAt.region === 'top') {
      return topItems(payload)[selectedAt.index ?? 0]?.hidden ?? false
    }
    return groups[selectedAt.group ?? 0]?.items?.[selectedAt.index ?? 0]?.hidden ?? false
  }, [payload, selectedAt, groups])

  // ---------- 保存与方案动作 ----------

  async function save() {
    setSaving(true)
    try {
      const body: Record<string, unknown> = {
        name: schemeName || '未命名方案',
        scope,
        payload: JSON.stringify(payload),
      }
      // ROLE / PROJECT 档要指明归属（后端据此判权限与生效范围）
      if ((scope === 'ROLE' || scope === 'PROJECT') && owner) {
        body.owner = owner
      }
      if (activeId === null) {
        const created = await http.post<{ id: number }>('/api/v1/layout/schemes', body)
        setActiveId(created.id)
        message.success('方案已保存')
      } else {
        await http.put(`/api/v1/layout/schemes/${activeId}`, body)
        message.success('方案已更新')
      }
      setDirty(false)
      await loadSchemes()
    } catch (cause) {
      showError(cause)
    } finally {
      setSaving(false)
    }
  }

  async function activate(id: number) {
    try {
      await http.post(`/api/v1/layout/schemes/${id}/activate`, {})
      message.success('已设为该档的生效方案（刷新后生效）')
      await loadSchemes()
    } catch (cause) {
      showError(cause)
    }
  }

  async function duplicate(id: number) {
    try {
      const created = await http.post<{ id: number }>(`/api/v1/layout/schemes/${id}/duplicate`, {})
      message.success('已复制一份，可自由修改')
      await loadSchemes()
      await openScheme(created.id)
    } catch (cause) {
      showError(cause)
    }
  }

  async function remove(id: number) {
    try {
      await http.del(`/api/v1/layout/schemes/${id}`)
      message.success('方案已删除')
      if (activeId === id) {
        setActiveId(null)
        setPayload({})
        setSchemeName('')
        setSelectedKey(null)
        setSelectedAt(null)
      }
      await loadSchemes()
    } catch (cause) {
      showError(cause)
    }
  }

  /** 从零开始摆一套新方案 */
  function newScheme() {
    setActiveId(null)
    setSchemeName('新方案')
    setScope('USER')
    setOwner('')
    setPayload({
      kind: 'sider-only',
      regions: {
        top: { items: [] },
        sider: { width: 220, collapsible: true, groups: [] },
        command: { enabled: true },
        tabs: { enabled: false },
      },
    })
    setSelectedKey(null)
    setSelectedAt(null)
    setTarget('top')
    setDirty(false)
  }

  /** 导出 JSON（方案可版本化 / 跨环境搬运） */
  function exportJson() {
    const blob = new Blob([JSON.stringify(payload, null, 2)], { type: 'application/json' })
    const url = URL.createObjectURL(blob)
    const anchor = document.createElement('a')
    anchor.href = url
    anchor.download = `${schemeName || 'layout'}.json`
    anchor.click()
    URL.revokeObjectURL(url)
  }

  /** 导入 JSON（覆盖当前编排） */
  function importJson(file: File) {
    void file.text().then((text) => {
      setPayload(parsePayload(text))
      setDirty(true)
      message.success('已导入（未保存，保存后生效）')
    })
  }

  // ---------- 步骤指引（当前进行到哪一步） ----------
  const isEmptyPayload = tops.length === 0 && groups.length === 0
  const stepCurrent = activeId === null && isEmptyPayload
    ? 0
    : isEmptyPayload
      ? 1
      : dirty ? 2 : 3

  const currentScheme = schemes.find((row) => row.id === activeId)

  // ---------- 画布条目（顶栏 / 左栏共用的行渲染） ----------
  const renderRow = (
    item: LayoutItem,
    index: number,
    region: 'top' | 'sider',
    groupIndex?: number,
  ) => {
    const hit = region === 'top'
      ? resolved.layout.top.find((entry) => entry.key === item.key)
      : resolved.layout.sider.groups[groupIndex ?? 0]?.items.find((entry) => entry.key === item.key)
    const label = item.label ?? catalog.find((entry) => entry.key === item.key)?.label ?? item.key
    const isSelected = selectedKey === item.key
    return (
      <div
        key={`${region}:${groupIndex ?? 0}:${item.key}`}
        onClick={() => select(item.key, region === 'top' ? { region: 'top', index } : { region: 'sider', group: groupIndex, index })}
        style={{
          display: 'flex', alignItems: 'center', gap: 6,
          padding: '4px 8px', borderRadius: 4, cursor: 'pointer',
          background: isSelected ? '#e6f4ff' : '#fff',
          border: `1px solid ${isSelected ? '#91caff' : '#f0f0f0'}`,
          marginBottom: 4,
        }}
      >
        <DragOutlined style={{ color: '#bfbfbf', fontSize: 12 }} />
        {renaming === item.key ? (
          <Input
            size="small"
            autoFocus
            defaultValue={label}
            style={{ flex: 1, fontSize: 13 }}
            onClick={(event) => event.stopPropagation()}
            onPressEnter={(event) => commitRename((event.target as HTMLInputElement).value, index, region, groupIndex)}
            onBlur={(event) => commitRename(event.target.value, index, region, groupIndex)}
          />
        ) : (
          <Typography.Text style={{ flex: 1, fontSize: 13 }} ellipsis>
            {label}
            {item.key === 'type:current' && <Tag style={{ marginLeft: 4 }} color="blue">宏</Tag>}
            {item.builtin && <Tag style={{ marginLeft: 4 }}>内置</Tag>}
          </Typography.Text>
        )}
        {/* 内置元素直接标出它是干什么的（「完全看不懂」的直接回答） */}
        {item.builtin && (BUILTIN_HINT[item.key] ?? '') !== '' && (
          <Typography.Text type="secondary" style={{ fontSize: 11 }}>{BUILTIN_HINT[item.key]}</Typography.Text>
        )}
        {!item.builtin && hit?.path && (
          <Typography.Text type="secondary" style={{ fontSize: 11 }}>{hit.path}</Typography.Text>
        )}
        <Tooltip title="重命名（只改这套方案里的显示名）">
          <Button
            size="small" type="text" icon={<EditOutlined />}
            onClick={(event) => { event.stopPropagation(); setRenaming(item.key) }}
          />
        </Tooltip>
        <Tooltip title="上移">
          <Button
            size="small" type="text" icon={<ArrowUpOutlined />}
            onClick={(event) => {
              event.stopPropagation()
              updatePayload(region === 'top'
                ? moveTopItem(payload, index, -1)
                : moveItem(payload, groupIndex ?? 0, index, -1))
            }}
          />
        </Tooltip>
        <Tooltip title="下移">
          <Button
            size="small" type="text" icon={<ArrowDownOutlined />}
            onClick={(event) => {
              event.stopPropagation()
              updatePayload(region === 'top'
                ? moveTopItem(payload, index, 1)
                : moveItem(payload, groupIndex ?? 0, index, 1))
            }}
          />
        </Tooltip>
        <Tooltip title="移除">
          <Button
            size="small" type="text" danger icon={<DeleteOutlined />}
            onClick={(event) => {
              event.stopPropagation()
              updatePayload(region === 'top'
                ? removeTopItem(payload, index)
                : removeItem(payload, groupIndex ?? 0, index))
              setSelectedKey(null)
              setSelectedAt(null)
            }}
          />
        </Tooltip>
      </div>
    )
  }

  return (
    <Space orientation="vertical" size={12} style={{ display: 'flex' }}>
      {/* ── ① 方案栏：选哪套方案 → 它的元信息 → 方案级动作 ── */}
      <Card size="small">
        <div style={{ display: 'flex', alignItems: 'baseline', gap: 8, marginBottom: 10 }}>
          <Typography.Title level={4} style={{ margin: 0 }}>布局设计器</Typography.Title>
          <Typography.Text type="secondary" style={{ fontSize: 12 }}>
            在这里设计外壳的「怎么摆」——改完保存、设为生效，刷新即可看到
          </Typography.Text>
        </div>
        <Steps
          size="small"
          current={stepCurrent}
          style={{ marginBottom: 12 }}
          items={[
            { title: '选方案 / 新建', description: '改哪一套' },
            { title: '挑入口', description: '左侧点「+」加进来' },
            { title: '摆位置', description: '中间画布调顺序 / 归组' },
            { title: '保存 → 设为生效', description: '改完才对外可见' },
          ]}
        />
        <Row gutter={[8, 8]} align="middle">
          <Col xs={24} md={7}>
            <Space.Compact style={{ width: '100%' }}>
              <Select
                style={{ width: '100%' }}
                placeholder="选择要修改的方案"
                value={activeId ?? undefined}
                onChange={(value: number) => void openScheme(value)}
                options={schemes.map((row) => ({
                  value: row.id as number,
                  label: `${row.name}${row.isDefault ? '（生效中）' : ''} · ${SCOPE_LABEL[row.scope ?? ''] ?? row.scope}`,
                }))}
              />
              <Button onClick={newScheme} icon={<PlusOutlined />}>新建</Button>
            </Space.Compact>
          </Col>
          <Col xs={24} md={6}>
            <Input
              value={schemeName}
              placeholder="方案名称"
              onChange={(event) => {
                setSchemeName(event.target.value)
                setDirty(true)
              }}
            />
          </Col>
          <Col xs={12} md={4}>
            <Select
              style={{ width: '100%' }}
              value={scope}
              onChange={(value) => {
                setScope(value)
                setDirty(true)
              }}
              options={[
                { value: 'USER', label: '个人（只有我）' },
                { value: 'PROJECT', label: '项目（本项目）' },
                { value: 'ROLE', label: '角色（按岗位）' },
                { value: 'PLATFORM', label: '平台（所有人）' },
              ]}
            />
          </Col>
          <Col xs={12} md={3}>
            {(scope === 'ROLE' || scope === 'PROJECT') && (
              <Input
                value={owner}
                placeholder={scope === 'ROLE' ? '角色码' : '项目 id'}
                onChange={(event) => {
                  setOwner(event.target.value)
                  setDirty(true)
                }}
              />
            )}
          </Col>
          <Col xs={24} md={4} style={{ textAlign: 'right' }}>
            <Space size={4}>
              <Tooltip title={currentScheme?.builtin ? '出厂预置方案不可删除' : '删除这套方案'}>
                <Button
                  icon={<DeleteOutlined />} danger disabled={!activeId || currentScheme?.builtin}
                  onClick={() => activeId && void remove(activeId)}
                />
              </Tooltip>
              <Tooltip title={currentScheme?.builtin ? '出厂预置方案：先复制一份再改' : '复制一份（归本人）'}>
                <Button
                  icon={<CopyOutlined />} disabled={!activeId}
                  onClick={() => activeId && void duplicate(activeId)}
                />
              </Tooltip>
              <Tooltip title="设为该档的生效方案">
                <Button
                  type="dashed" icon={<StarOutlined />} disabled={!activeId || currentScheme?.isDefault}
                  onClick={() => activeId && void activate(activeId)}
                >
                  设为生效
                </Button>
              </Tooltip>
            </Space>
          </Col>
          <Col xs={24} md={24} style={{ textAlign: 'right' }}>
            <Space size={4}>
              <Button icon={<EyeOutlined />} onClick={() => setPreviewOpen(true)}>预览</Button>
              <Upload
                accept=".json" showUploadList={false} beforeUpload={(file) => { importJson(file); return false }}
              >
                <Button icon={<UploadOutlined />}>导入</Button>
              </Upload>
              <Button icon={<DownloadOutlined />} onClick={exportJson}>导出</Button>
              <Button type="primary" loading={saving} onClick={() => void save()} icon={<SaveOutlined />}>
                保存
              </Button>
            </Space>
          </Col>
        </Row>
        <Alert
          type="info"
          showIcon
          style={{ marginTop: 12 }}
          message="布局是数据：改的是「怎么摆」，不是「能不能进」。"
          description="想改哪一套先在上面选中（出厂预置方案点「复制」后再改）；改完「保存」→「设为生效」，刷新页面即可看到。"
        />
      </Card>

      <Row gutter={12}>
        {/* ── ② 可用入口：选目标位置 → 搜索 → 点条目加进去 ── */}
        <Col xs={24} lg={6}>
          <Card
            size="small"
            title={<Space size={6}><AppstoreOutlined />可用入口</Space>}
            extra={<Typography.Text type="secondary" style={{ fontSize: 12 }}>剩 {paletteRows.length} 个</Typography.Text>}
            styles={{ body: { padding: 12 } }}
          >
            <Space direction="vertical" size={8} style={{ display: 'flex', width: '100%' }}>
              <Select
                style={{ width: '100%' }}
                value={target}
                onChange={setTarget}
                options={targetOptions}
              />
              <Input
                allowClear
                placeholder="搜索入口（名称 / key）"
                prefix={<SearchOutlined style={{ color: '#bfbfbf' }} />}
                value={paletteKeyword}
                onChange={(event) => setPaletteKeyword(event.target.value)}
              />
              <div style={{ maxHeight: 360, overflowY: 'auto' }}>
                {paletteRows.length === 0 ? (
                  <Empty
                    image={Empty.PRESENTED_IMAGE_SIMPLE}
                    description={<Typography.Text type="secondary" style={{ fontSize: 12 }}>
                      {unusedCatalog.length === 0 ? '平台上的入口都已编排进这套方案' : '没有匹配的入口'}
                    </Typography.Text>}
                  />
                ) : (
                  <List
                    size="small"
                    split={false}
                    dataSource={paletteRows}
                    renderItem={(item) => (
                      <List.Item
                        style={{ padding: '4px 0', cursor: 'pointer' }}
                        onClick={() => addToTarget({ key: item.key, label: item.label })}
                      >
                        <Space size={6} style={{ width: '100%' }}>
                          <Typography.Text style={{ flex: 1, fontSize: 13 }} ellipsis>
                            {item.label}
                          </Typography.Text>
                          {item.path && (
                            <Typography.Text type="secondary" style={{ fontSize: 11 }}>{item.path}</Typography.Text>
                          )}
                          <Button size="small" type="text" icon={<PlusOutlined />} />
                        </Space>
                      </List.Item>
                    )}
                  />
                )}
              </div>
              {/* 内置元素只能进顶栏（它们不是页面，放进左栏会点出 404） */}
              {target === 'top' && unusedBuiltins.length > 0 && (
                <>
                  <Divider style={{ margin: '4px 0' }} plain>
                    <Typography.Text type="secondary" style={{ fontSize: 11 }}>内置元素（仅顶栏）</Typography.Text>
                  </Divider>
                  {unusedBuiltins.map((item) => (
                    <div
                      key={item.key}
                      style={{ display: 'flex', alignItems: 'center', gap: 6, cursor: 'pointer', padding: '2px 0' }}
                      onClick={() => addToTarget({ key: item.key, label: item.label ?? item.key, builtin: true })}
                    >
                      <div style={{ flex: 1 }}>
                        <Typography.Text style={{ fontSize: 13 }}>{item.label}</Typography.Text>
                        <div>
                          <Typography.Text type="secondary" style={{ fontSize: 11 }}>
                            {BUILTIN_HINT[item.key] ?? ''}
                          </Typography.Text>
                        </div>
                      </div>
                      <Button size="small" type="text" icon={<PlusOutlined />} />
                    </div>
                  ))}
                </>
              )}
              {groups.length === 0 && target === 'top' && (
                <Typography.Text type="secondary" style={{ fontSize: 12 }}>
                  左栏还是空的：先在画布里「加一个分组」，就能把入口加到左栏了。
                </Typography.Text>
              )}
            </Space>
          </Card>
        </Col>

        {/* ── ③ 画布：顶栏 / 左栏两区分明，条目按外壳的样子摆 ── */}
        <Col xs={24} lg={12}>
          <Card
            size="small"
            title={<Space size={6}><LayoutOutlined />画布</Space>}
            extra={dirty ? <Badge status="warning" text="未保存" /> : <Badge status="success" text="已保存" />}
            styles={{ body: { padding: 12 } }}
          >
            {/* 顶栏区 */}
            <div style={{ border: '1px dashed #d9d9d9', borderRadius: 6, padding: 8, marginBottom: 8, background: '#fafafa' }}>
              <Space size={6} style={{ marginBottom: 4 }}>
                <Typography.Text strong style={{ fontSize: 12 }}>顶栏</Typography.Text>
                <Typography.Text type="secondary" style={{ fontSize: 11 }}>
                  品牌右侧的一行入口（放「概览」等直达项与内置元素）
                </Typography.Text>
              </Space>
              {tops.length === 0 ? (
                <Typography.Text type="secondary" style={{ fontSize: 12 }}>
                  空——从左侧「加到：顶栏」点一个入口试试
                </Typography.Text>
              ) : (
                tops.map((item, index) => renderRow(item, index, 'top'))
              )}
            </div>

            {/* 左栏区 */}
            <div style={{ border: '1px dashed #d9d9d9', borderRadius: 6, padding: 8, background: '#fafafa' }}>
              <Space size={6} style={{ marginBottom: 4 }}>
                <Typography.Text strong style={{ fontSize: 12 }}>左栏</Typography.Text>
                <Typography.Text type="secondary" style={{ fontSize: 11 }}>
                  分组显示，组内顺序即显示顺序
                </Typography.Text>
              </Space>
              {groups.length === 0 ? (
                <Typography.Text type="secondary" style={{ fontSize: 12 }}>还没有分组——点下面的「加一个分组」开始</Typography.Text>
              ) : (
                groups.map((group: LayoutGroup, groupIndex: number) => (
                  <div
                    key={`${group.title}-${groupIndex}`}
                    style={{
                      background: '#fff', border: '1px solid #f0f0f0', borderRadius: 4,
                      padding: 8, marginBottom: 8,
                    }}
                  >
                    <Space size={6} style={{ width: '100%', marginBottom: 4 }}>
                      <Input
                        size="small"
                        value={group.title}
                        style={{ width: 160 }}
                        onChange={(event) => updatePayload(renameGroup(payload, groupIndex, event.target.value))}
                      />
                      <Typography.Text type="secondary" style={{ fontSize: 11 }}>
                        {(group.items ?? []).length} 项
                      </Typography.Text>
                      <Tooltip title="删掉这个分组（组内条目一并移除）">
                        <Button
                          size="small" type="text" danger icon={<DeleteOutlined />}
                          onClick={() => updatePayload(removeGroup(payload, groupIndex))}
                        />
                      </Tooltip>
                    </Space>
                    {(group.items ?? []).length === 0 ? (
                      <Typography.Text type="secondary" style={{ fontSize: 12 }}>
                        空组——把左侧目标切成「左栏 › {group.title}」再点入口
                      </Typography.Text>
                    ) : (
                      (group.items ?? []).map((item, itemIndex) => renderRow(item, itemIndex, 'sider', groupIndex))
                    )}
                  </div>
                ))
              )}
              <Button
                block icon={<PlusOutlined />}
                onClick={() => updatePayload(addGroup(payload, `分组 ${groups.length + 1}`))}
              >
                加一个分组
              </Button>
            </div>

            {warnings.length > 0 && (
              <Alert
                type="warning"
                showIcon
                style={{ marginTop: 12 }}
                message={`${warnings.length} 个条目被跳过（平台上没有这个入口）`}
                description={warnings.map((warning) => (
                  <div key={warning.key}>
                    <Typography.Text style={{ fontSize: 12 }}>{warning.key}：{warning.reason}</Typography.Text>
                  </div>
                ))}
              />
            )}
          </Card>
        </Col>

        {/* ── 右侧：方案级设置 + 选中条目属性 ── */}
        <Col xs={24} lg={6}>
          <Card size="small" title="设置" styles={{ body: { padding: 12 } }}>
            <Typography.Text strong style={{ fontSize: 12 }}>方案设置</Typography.Text>
            <div style={{ marginTop: 8 }}>
              <Field label="形态" tip="整套外壳的形状。双栏工作台＝左栏为主；类型工作台＝顶栏放直达项 + 左栏放分组。">
                <Select
                  style={{ width: '100%' }}
                  value={payload.kind ?? 'sider-only'}
                  onChange={(value) => updatePayload({ ...payload, kind: value })}
                  options={[
                    { value: 'sider-only', label: '双栏工作台（左栏为主）' },
                    { value: 'top+sider', label: '类型工作台（顶栏 + 左栏）' },
                    { value: 'top+portal', label: '门户卡片（首页卡片网格）' },
                    { value: 'top+drawer', label: '沉浸抽屉（悬浮滑出）' },
                    { value: 'command', label: '命令优先（一切经 ⌘K）' },
                  ]}
                />
              </Field>
              <Field label="左栏宽度（像素）" tip="左栏展开时的宽度，160~400。收起后固定 56（只留图标）。">
                <InputNumber
                  style={{ width: '100%' }}
                  min={160}
                  max={400}
                  value={payload.regions?.sider?.width ?? 220}
                  onChange={(value) => patchSider({ width: value ?? 220 })}
                />
              </Field>
              <Field label="左栏可折叠" tip="允许用户点左栏底部的把手把左栏收起（收起后只留图标，鼠标悬停出提示）。">
                <Switch
                  size="small"
                  checked={payload.regions?.sider?.collapsible ?? true}
                  onChange={(checked) => patchSider({ collapsible: checked })}
                />
              </Field>
              <Field
                label="左栏初始收起"
                tip="用户第一次看到时的样子：左栏直接是收起的。他手动点过把手后，以他自己的选择为准。"
              >
                <Switch
                  size="small"
                  checked={payload.regions?.sider?.defaultCollapsed ?? false}
                  onChange={(checked) => patchSider({ defaultCollapsed: checked })}
                />
              </Field>
              <Field
                label="折叠时悬停展开"
                tip="左栏收起时，鼠标移进左栏会临时展开、移出自动收起——不用点把手也能看到完整菜单。"
              >
                <Switch
                  size="small"
                  checked={payload.interactions?.hoverPeek ?? false}
                  onChange={(checked) => patchInteractions({ hoverPeek: checked })}
                />
              </Field>
              <Field label="界面密度" tip="紧凑档压小菜单行高与分组标题，一屏能看更多菜单项（只影响外壳菜单，不影响页面内容）。">
                <Select
                  style={{ width: '100%' }}
                  value={payload.interactions?.density ?? 'comfortable'}
                  onChange={(value) => patchInteractions({ density: value })}
                  options={[
                    { value: 'comfortable', label: '标准（缺省）' },
                    { value: 'compact', label: '紧凑（菜单更小）' },
                  ]}
                />
              </Field>
              <Field label="品牌位置" tip="平台名称 / Logo 放顶栏左侧（缺省），还是放左栏顶部——后者能给顶栏腾出更多横向空间。">
                <Select
                  style={{ width: '100%' }}
                  value={payload.theme?.brandInHeader ?? true}
                  onChange={(value) => updatePayload({
                    ...payload,
                    theme: { ...(payload.theme ?? {}), brandInHeader: value },
                  })}
                  options={[
                    { value: true, label: '顶栏（缺省）' },
                    { value: false, label: '左栏顶部' },
                  ]}
                />
              </Field>
              <Field label="⌘K 命令面板" tip="顶栏显示「搜菜单」按钮，并支持按 ⌘K / Ctrl+K 弹出全局搜索。">
                <Switch
                  size="small"
                  checked={payload.regions?.command?.enabled ?? true}
                  onChange={(checked) => updatePayload({
                    ...payload,
                    regions: { ...payload.regions, command: { enabled: checked } },
                  })}
                />
              </Field>
              <Field
                label="标签页多开"
                tip="内容区上方出现一排「已打开页面」页签，像 IDE 一样在多个页面间切换、可单独关闭（本机记住，刷新不丢）。"
              >
                <Switch
                  size="small"
                  checked={payload.regions?.tabs?.enabled ?? false}
                  onChange={(checked) => updatePayload({
                    ...payload,
                    regions: { ...payload.regions, tabs: { enabled: checked } },
                  })}
                />
              </Field>
              <Field
                label="分栏视图"
                tip="把内容区一分为二、左右并排看两个页面。外壳尚未实现——先在这里占位，避免以后改数据结构。"
                extra={<Tag style={{ marginLeft: 0 }}>预留</Tag>}
              >
                <Switch size="small" checked={false} disabled />
              </Field>
            </div>

            <Divider style={{ margin: '12px 0' }} />

            <Typography.Text strong style={{ fontSize: 12 }}>选中条目</Typography.Text>
            {!selected ? (
              <div style={{ marginTop: 8 }}>
                <Typography.Text type="secondary" style={{ fontSize: 12 }}>
                  点画布里的条目，在这里改它的文案 / 路径 / 图标。
                </Typography.Text>
              </div>
            ) : (
              <Space direction="vertical" size={6} style={{ display: 'flex', width: '100%', marginTop: 8 }}>
                <Input
                  size="small"
                  value={selected.label}
                  placeholder="文案"
                  onChange={(event) => patchSelected({ label: event.target.value })}
                />
                <Input
                  size="small"
                  value={selected.path ?? ''}
                  placeholder="目标路径（留空用平台的）"
                  onChange={(event) => patchSelected({ target: event.target.value })}
                />
                <Input
                  size="small"
                  value={selected.icon ?? ''}
                  placeholder="图标名（如 BugOutlined）"
                  onChange={(event) => patchSelected({ icon: event.target.value })}
                />
                <Space size={8}>
                  <Switch
                    size="small"
                    checked={!selectedHidden}
                    onChange={(checked) => patchSelected({ hidden: !checked })}
                  />
                  <Typography.Text style={{ fontSize: 12 }}>显示</Typography.Text>
                </Space>
                {selectedAt?.region === 'sider' && groups.length > 1 && (
                  <Select
                    size="small"
                    style={{ width: '100%' }}
                    value={selectedAt.group}
                    onChange={(value) => relocate(value)}
                    options={groups.map((group, index) => ({ value: index, label: `移到「${group.title}」` }))}
                  />
                )}
                <Button size="small" danger block icon={<DeleteOutlined />} onClick={removeSelected}>
                  移除该条目
                </Button>
              </Space>
            )}

            <Divider style={{ margin: '12px 0' }} />

            <Button block icon={<UnorderedListOutlined />} onClick={() => setManageOpen(true)}>
              管理全部方案（{schemes.length}）
            </Button>
          </Card>
        </Col>
      </Row>

      {/* ── 预览：按当前编排渲染成外壳的样子（改完长什么样，先看再存） ── */}
      <Modal
        title="预览（按当前编排渲染，与线上同一套解析）"
        open={previewOpen}
        onCancel={() => setPreviewOpen(false)}
        footer={null}
        width={960}
      >
        <div style={{ border: '1px solid #d9d9d9', borderRadius: 8, overflow: 'hidden' }}>
          {/* 顶栏 */}
          <div style={{
            display: 'flex', alignItems: 'center', gap: 16,
            padding: '8px 14px', borderBottom: '1px solid #f0f0f0', background: '#fff',
          }}>
            <strong style={{ fontSize: 14 }}>平台名称</strong>
            <div style={{ display: 'flex', gap: 14, flex: 1 }}>
              {resolved.layout.top.filter((item) => !item.builtin).map((item) => (
                <span key={item.key} style={{ fontSize: 13, color: '#1677ff' }}>{item.label}</span>
              ))}
            </div>
            <Typography.Text type="secondary" style={{ fontSize: 12 }}>
              工作空间切换器 · 工具 · 头像
            </Typography.Text>
          </div>
          <div style={{ display: 'flex', minHeight: 340 }}>
            {/* 左栏 */}
            {resolved.layout.sider.groups.length > 0 && (
              <div style={{
                width: resolved.layout.sider.width,
                borderRight: '1px solid #f0f0f0', background: '#fafafa', padding: '10px 0',
              }}>
                {resolved.layout.sider.groups.map((group) => (
                  <div key={group.title} style={{ padding: '4px 14px 10px' }}>
                    <Typography.Text type="secondary" style={{ fontSize: 11 }}>{group.title}</Typography.Text>
                    {group.items.map((item) => (
                      <div key={item.key} style={{ fontSize: 13, padding: '2px 0', color: '#262626' }}>
                        {item.label}
                      </div>
                    ))}
                  </div>
                ))}
              </div>
            )}
            <div style={{
              flex: 1, display: 'flex', alignItems: 'center', justifyContent: 'center',
              color: '#bfbfbf', fontSize: 13, background: '#fff',
            }}>
              内容区（页面由点开的入口决定）
            </div>
          </div>
        </div>
        {resolved.layout.sider.groups.length === 0 && resolved.layout.top.length === 0 && (
          <Alert
            style={{ marginTop: 12 }} type="warning" showIcon
            message="当前编排是空的——先从左栏挑入口加进来，预览才有内容。"
          />
        )}
      </Modal>

      {/* ── 方案管理：全部方案的切换 / 复制 / 设为生效 / 删除 ── */}
      <Modal
        title="全部方案"
        open={manageOpen}
        onCancel={() => setManageOpen(false)}
        footer={null}
        width={860}
      >
        <Table<LayoutScheme>
          rowKey="id"
          size="small"
          dataSource={schemes}
          pagination={false}
          columns={[
            { title: '名称', dataIndex: 'name' },
            {
              title: '作用域',
              dataIndex: 'scope',
              width: 100,
              render: (value: string) => <Tag>{SCOPE_LABEL[value] ?? value}</Tag>,
            },
            { title: '端', dataIndex: 'client', width: 60 },
            {
              title: '状态',
              width: 90,
              render: (_: unknown, row: LayoutScheme) => (row.isDefault ? <Tag color="green">生效中</Tag> : null),
            },
            {
              title: '操作',
              width: 250,
              render: (_: unknown, row: LayoutScheme) => (
                <Space size={2}>
                  <Button
                    size="small" type="link"
                    onClick={() => { void openScheme(row.id as number); setManageOpen(false) }}
                  >
                    编辑
                  </Button>
                  <Button size="small" type="link" onClick={() => void duplicate(row.id as number)}>复制</Button>
                  <Button
                    size="small" type="link" icon={<StarOutlined />} disabled={row.isDefault}
                    onClick={() => void activate(row.id as number)}
                  >
                    设为生效
                  </Button>
                  {!row.builtin && (
                    <Button size="small" type="link" danger onClick={() => void remove(row.id as number)}>删除</Button>
                  )}
                </Space>
              ),
            },
          ]}
        />
      </Modal>
    </Space>
  )
}

/** 作用域显示名（下拉与表格共用，一处定义） */
const SCOPE_LABEL: Record<string, string> = {
  PLATFORM: '平台',
  ROLE: '角色',
  PROJECT: '项目',
  USER: '个人',
}

/**
 * 内置元素说明：画布上**直接显示**——这些条目此前只有名字（「工作空间」「标签页多开」），
 * 没人知道是干什么的（S-84：布局支持的交互元素要能看懂）。
 */
const BUILTIN_HINT: Record<string, string> = {
  workspace: '顶栏右上角的三段下拉：被测系统 → 项目 → 工作类型',
  search: '顶栏的「搜菜单」入口（等同 ⌘K / Ctrl+K）',
}

/**
 * 设置项一行：标签 + 说明问号 + 可选的「预留」标记 + 控件。
 *
 * <p>每一项都带一句**人话说明**——设计器里「调了不知道在调什么」的根因就是没有说明。</p>
 */
function Field({ label, tip, extra, children }: {
  label: string
  tip: string
  extra?: ReactNode
  children: ReactNode
}) {
  return (
    <div style={{ marginBottom: 10 }}>
      <div style={{ display: 'flex', alignItems: 'center', gap: 4, marginBottom: 2 }}>
        <Typography.Text type="secondary" style={{ fontSize: 12 }}>{label}</Typography.Text>
        <Tooltip title={tip}>
          <QuestionCircleOutlined style={{ fontSize: 12, color: '#bfbfbf', cursor: 'help' }} />
        </Tooltip>
        {extra}
      </div>
      {children}
    </div>
  )
}

import { useCallback, useEffect, useRef, useState } from 'react'
import { Alert, Button, Card, Checkbox, Dropdown, Empty, Form, Input, Modal, Popconfirm, Select, Space, Spin, Tag, Tooltip, Typography, message } from 'antd'
import { ArrowDownOutlined, ArrowUpOutlined, DeleteOutlined, EditOutlined, PlusOutlined, ReloadOutlined, SettingOutlined } from '@ant-design/icons'
import { MarkdownEditor, OptionDictEditor, useOptions, PageTitle, showError } from '@hermitix-orbit/plugin-ui'
import type { PluginPageProps } from '@hermitix-orbit/plugin-ui'
import TodoComments from './TodoComments'
import TodoWorklog from './TodoWorklog'
import WebhookModal from './WebhookModal'

/**
 * 看板（阶段 + 卡片 + 拖拽流转）。
 *
 * <p>数据：`GET /api/v1/board`（宿主按当前工作空间自动前缀）一次返回阶段与卡片。拖拽落位走
 * `PATCH /api/v1/todos/{id}/move`，**带 `version` 做乐观并发控制**。</p>
 *
 * <p>阶段：可**改名**（`PUT /lanes/{id}`）、可增删；新建项目首次打开时按基础配置
 * `board.default.lanes` 惰性建默认阶段。卡片：标题之外的**描述 / 优先级 / 指派 / 标签**
 * 都可在详情弹窗里编辑。</p>
 */
interface Todo {
  id: number
  key?: string
  title: string
  description?: string
  laneId: number
  rank: number
  version: number
  priority?: string
  assignee?: string
  tags?: string[]
  /** 卡片工时合计（小时，后端带出） */
  worklogHours?: number
  /** 完成时间（拖进「完成」阶段时后端记；读链路带出——S-42） */
  doneAt?: string
  /** 已归档的卡片默认不出现在看板上 */
  archived?: boolean
}

interface Lane {
  id: number
  name: string
  isDone?: boolean
  orderIndex?: number
  wipLimit?: number
  color?: string
  todos?: Todo[]
}

/** 卡片优先级的**兜底配色**（按值）；自定义值未命中时回落到 `default`。 */
const PRIORITY_COLOR: Record<string, string> = { HIGH: 'red', MEDIUM: 'orange', LOW: 'default' }
/** 优先级选项的内置默认串（可被平台字典 `board.priority.options` 覆盖）。 */
const DEFAULT_PRIORITIES = 'HIGH:高,MEDIUM:中,LOW:低'

/** 相邻两张卡片的 rank 之间取中点；两端则各让开一个步长 */
function rankBetween(before: Todo | undefined, after: Todo | undefined): number {
  const STEP = 1024
  if (!before && !after) {
    return STEP
  }
  if (!before && after) {
    return after.rank - STEP
  }
  if (before && !after) {
    return before.rank + STEP
  }
  return (before!.rank + after!.rank) / 2
}

const splitTags = (value?: string): string[] =>
  (value ?? '').split(',').map((t) => t.trim()).filter(Boolean)

export default function BoardView({ http, hasPermission, isAdmin, user }: PluginPageProps) {
  const [lanes, setLanes] = useState<Lane[]>([])
  const [loading, setLoading] = useState(true)
  const [error, setError] = useState<string | null>(null)

  /** 卡片优先级选项：平台字典可自定义（`board.priority.options`），无则用内置默认。 */
  const { options: priorityOptions, reload: reloadPriorities } = useOptions(http, 'board.priority.options', DEFAULT_PRIORITIES)

  const [creating, setCreating] = useState(false)
  const [editingTodo, setEditingTodo] = useState<Todo | null>(null)
  const [laneManagerOpen, setLaneManagerOpen] = useState(false)
  const [renamingLane, setRenamingLane] = useState<Lane | null>(null)
  const [laneName, setLaneName] = useState('')
  /** 「管理阶段」弹窗里「新阶段」输入框（与改名弹窗的 laneName 分开，免互相踩） */
  const [newLaneName, setNewLaneName] = useState('')
  /** 项目成员：卡片只能指派给成员 */
  const [members, setMembers] = useState<{ userId: number; username: string; nickname?: string }[]>([])
  const [showArchived, setShowArchived] = useState(false)
  const [todoForm] = Form.useForm()

  const canCreate = hasPermission('todo:create')
  const canDelete = hasPermission('todo:delete')
  const canMove = hasPermission('todo:move')
  const canConfigure = hasPermission('project:configure')
  const canArchive = hasPermission('todo:archive')
  const canComment = hasPermission('todo:comment')
  const canLog = hasPermission('todo:worklog')
  /** 项目级看板导入导出（跨工作类型） */
  const canViewProjectBoard = hasPermission('board:view:project')
  const canImportProjectBoard = hasPermission('board:manage:project')
  const [shareOpen, setShareOpen] = useState(false)
  const [shareToken, setShareToken] = useState<string | null>(null)
  const [shareBusy, setShareBusy] = useState(false)
  const [importOpen, setImportOpen] = useState(false)
  const [importMode, setImportMode] = useState<'MERGE' | 'REPLACE'>('MERGE')
  /** 导入范围：当前工作空间 / 整个项目（所有工作类型） */
  const [importScope, setImportScope] = useState<'workspace' | 'project'>('workspace')
  const [importText, setImportText] = useState('')
  const [importName, setImportName] = useState('')
  const [importBusy, setImportBusy] = useState(false)
  const [webhookOpen, setWebhookOpen] = useState(false)

  const draggingId = useRef<number | null>(null)

  const load = useCallback(async () => {
    setLoading(true)
    setError(null)
    try {
      const board = await http.get<{ lanes: Lane[] }>('/api/v1/board', showArchived ? { archived: 1 } : undefined)
      setLanes(board?.lanes ?? [])
    } catch (cause) {
      setError((cause as Error).message)
    } finally {
      setLoading(false)
    }
  }, [http, showArchived])

  /** 后台静默刷新：实时协作收到他人变更时用——不闪 loading、失败不打断界面 */
  const refresh = useCallback(async () => {
    try {
      const board = await http.get<{ lanes: Lane[] }>('/api/v1/board', showArchived ? { archived: 1 } : undefined)
      setLanes(board?.lanes ?? [])
    } catch {
      // 后台刷新失败保持现状，下次事件再来
    }
  }, [http, showArchived])

  useEffect(() => {
    void load()
  }, [load])

  // 实时协作（SSE）：订阅本工作空间的卡片变更，收到他人操作即静默刷新（自己的改动已本地更新，跳过）。
  // 复用宿主的 http.stream —— EventSource 不能带 Authorization，故走 fetch 流。
  const reloadTimer = useRef<number | null>(null)
  useEffect(() => {
    const close = http.stream('/api/v1/board/stream', {
      onEvent: (event, data) => {
        if (event !== 'board.todo.changed') {
          return
        }
        const operator = (data as { operator?: string } | null)?.operator
        if (operator && user?.username && operator === user.username) {
          return
        }
        if (reloadTimer.current !== null) {
          window.clearTimeout(reloadTimer.current)
        }
        reloadTimer.current = window.setTimeout(() => void refresh(), 300)
      },
    })
    return () => {
      close()
      if (reloadTimer.current !== null) {
        window.clearTimeout(reloadTimer.current)
        reloadTimer.current = null
      }
    }
  }, [http, refresh, user])

  // 成员列表：指派只能从项目成员里选
  useEffect(() => {
    http
      .get<{ userId: number; username: string; nickname?: string }[]>('/api/v1/members')
      .then((rows) => setMembers(rows ?? []))
      .catch(() => setMembers([]))
  }, [http])

  /** 落位：把卡片移到目标阶段的指定下标处 */
  const moveTodo = useCallback(
    async (todoId: number, targetLaneId: number, index: number) => {
      const source = lanes.flatMap((lane) => lane.todos ?? []).find((todo) => todo.id === todoId)
      const target = lanes.find((lane) => lane.id === targetLaneId)
      if (!source || !target) {
        return
      }
      const siblings = (target.todos ?? []).filter((todo) => todo.id !== todoId)
      const rank = rankBetween(siblings[index - 1], siblings[index])

      setLanes((previous) =>
        previous.map((lane) => {
          const without = (lane.todos ?? []).filter((todo) => todo.id !== todoId)
          if (lane.id !== targetLaneId) {
            return { ...lane, todos: without }
          }
          const insertAt = Math.max(0, Math.min(index, without.length))
          return {
            ...lane,
            todos: [...without.slice(0, insertAt), { ...source, laneId: targetLaneId, rank }, ...without.slice(insertAt)],
          }
        }),
      )

      try {
        await http.patch(`/api/v1/todos/${todoId}/move`, { laneId: targetLaneId, rank, version: source.version })
      } catch (cause) {
        showError(cause)
        await load()
      }
    },
    [http, lanes, load],
  )

  // S-298：表单填充改在**弹窗打开后**执行（useEffect 时序）——destroyOnHidden 下
  // 「先 setFieldsValue 再开弹窗」打的是未连接的 form 实例（antd 报警）。
  useEffect(() => {
    if (!creating && !editingTodo) return
    if (editingTodo) {
      todoForm.setFieldsValue({
        title: editingTodo.title,
        description: editingTodo.description,
        priority: editingTodo.priority ?? 'MEDIUM',
        assignee: editingTodo.assignee,
        tags: (editingTodo.tags ?? []).join(','),
      })
    } else {
      todoForm.resetFields()
      todoForm.setFieldsValue({ priority: 'MEDIUM' })
    }
  }, [creating, editingTodo])

  function openCreate() {
    setCreating(true)
  }

  function openDetail(todo: Todo) {
    setEditingTodo(todo)
  }

  async function submitTodo(values: { title: string; description?: string; priority?: string; assignee?: string; tags?: string }) {
    try {
      if (editingTodo) {
        await http.put(`/api/v1/todos/${editingTodo.id}`, {
          title: values.title,
          description: values.description,
          priority: values.priority,
          assignee: values.assignee,
          tags: splitTags(values.tags),
          version: editingTodo.version,
        })
        message.success('卡片已更新')
        setEditingTodo(null)
      } else {
        const firstLane = lanes[0]
        if (!firstLane) {
          message.warning('当前项目还没有阶段')
          return
        }
        await http.post('/api/v1/todos', {
          laneId: firstLane.id,
          title: values.title,
          description: values.description,
          priority: values.priority,
          assignee: values.assignee,
          tags: splitTags(values.tags),
        })
        message.success('卡片已创建')
        setCreating(false)
      }
      await load()
    } catch (cause) {
      showError(cause)
    }
  }

  /** 归档 / 恢复卡片 */
  async function toggleArchive(todo: Todo) {
    try {
      await http.patch(`/api/v1/todos/${todo.id}/archive`, { archived: !todo.archived })
      message.success(todo.archived ? '已恢复' : '已归档')
      setEditingTodo(null)
      await load()
    } catch (cause) {
      showError(cause)
    }
  }

  async function deleteTodo(todo: Todo) {
    try {
      await http.del(`/api/v1/todos/${todo.id}`)
      message.success('卡片已删除')
      setEditingTodo(null)
      await load()
    } catch (cause) {
      showError(cause)
    }
  }

  /** 新建阶段（「管理阶段」弹窗内用；成功返回 true，弹窗不关，便于连续加）。 */
  async function createLane(): Promise<boolean> {
    if (!newLaneName.trim()) {
      message.warning('请输入阶段名称')
      return false
    }
    try {
      await http.post('/api/v1/lanes', { name: newLaneName.trim() })
      message.success('阶段已添加')
      setNewLaneName('')
      await load()
      return true
    } catch (cause) {
      showError(cause)
      return false
    }
  }

  /**
   * 上移 / 下移一个阶段（「管理阶段」弹窗）。
   *
   * 走集合级的 `PUT /lanes`（体＝整份 id 顺序）——后端会校验「正好是这套阶段的一个排列」，
   * 逐条 PUT 是非原子的，中途失败会留下两个同序的阶段。
   */
  async function moveLane(index: number, delta: number) {
    const ids = lanes.map((lane) => lane.id)
    const target = index + delta
    if (target < 0 || target >= ids.length) {
      return
    }
    ;[ids[index], ids[target]] = [ids[target], ids[index]]
    try {
      await http.put('/api/v1/lanes', { ids })
      await load()
    } catch (cause) {
      showError(cause)
    }
  }

  async function renameLane() {
    if (!renamingLane) {
      return
    }
    if (!laneName.trim()) {
      message.warning('请输入阶段名称')
      return
    }
    try {
      // 必须带上原有的 isDone / orderIndex 等，否则会被当成「改掉了 Done 阶段」而报错
      await http.put(`/api/v1/lanes/${renamingLane.id}`, {
        name: laneName.trim(),
        isDone: !!renamingLane.isDone,
        orderIndex: renamingLane.orderIndex,
        wipLimit: renamingLane.wipLimit,
        color: renamingLane.color,
      })
      message.success('阶段已改名')
      setRenamingLane(null)
      setLaneName('')
      await load()
    } catch (cause) {
      showError(cause)
    }
  }

  async function deleteLane(laneId: number) {
    try {
      await http.del(`/api/v1/lanes/${laneId}`)
      message.success('阶段已删除')
      await load()
    } catch (cause) {
      showError(cause)
    }
  }

  if (error) {
    return <Alert type="error" showIcon message="打开看板失败" description={error} />
  }

  /** 打开分享弹窗：读当前分享 token（没有则显示「生成链接」）。 */
  async function openShare() {
    setShareOpen(true)
    try {
      const data = await http.get<{ token: string | null }>('/api/v1/board/share')
      setShareToken(data?.token ?? null)
    } catch {
      setShareToken(null)
    }
  }

  async function createShare() {
    setShareBusy(true)
    try {
      const data = await http.post<{ token: string | null }>('/api/v1/board/share', {})
      setShareToken(data?.token ?? null)
    } catch (cause) {
      showError(cause)
    } finally {
      setShareBusy(false)
    }
  }

  async function revokeShare() {
    setShareBusy(true)
    try {
      await http.del('/api/v1/board/share')
      setShareToken(null)
    } catch (cause) {
      showError(cause)
    } finally {
      setShareBusy(false)
    }
  }

  const shareUrl = shareToken ? `${window.location.origin}/share/board/${shareToken}` : ''

  /** 把一个对象存成 JSON 文件下载。 */
  function downloadJson(data: unknown, filename: string) {
    const blob = new Blob([JSON.stringify(data, null, 2)], { type: 'application/json' })
    const url = URL.createObjectURL(blob)
    const link = document.createElement('a')
    link.href = url
    link.download = filename
    link.click()
    URL.revokeObjectURL(url)
  }

  /** 导出当前工作空间看板为 JSON 并触发下载。 */
  async function exportBoard() {
    try {
      downloadJson(await http.get<Record<string, unknown>>('/api/v1/board/export'), `board-${Date.now()}.json`)
      message.success('已导出看板')
    } catch (cause) {
      showError(cause)
    }
  }

  /** 导出**整个项目**（所有工作类型）的看板为 JSON 并下载。 */
  async function exportProjectBoard() {
    try {
      downloadJson(await http.get<Record<string, unknown>>('/api/v1/project-board/export'),
        `project-board-${Date.now()}.json`)
      message.success('已导出整个项目的看板')
    } catch (cause) {
      showError(cause)
    }
  }

  /** 读入 JSON 文件内容（导入用）。 */
  function readImportFile(file: File) {
    setImportName(file.name)
    const reader = new FileReader()
    reader.onload = () => setImportText(String(reader.result ?? ''))
    reader.readAsText(file)
  }

  /** 导入看板 JSON（MERGE 追加 / REPLACE 覆盖）；范围决定是当前工作空间还是整个项目。 */
  async function importBoard() {
    if (!importText) {
      message.error('请选择要导入的 JSON 文件')
      return
    }
    let parsed: { lanes?: unknown[]; boards?: unknown[] }
    try {
      parsed = JSON.parse(importText)
    } catch {
      message.error('JSON 解析失败')
      return
    }
    const isProject = importScope === 'project'
    // 项目级导出是 { boards: [...] }；单工作空间导出是 { lanes: [...] }（也允许直接给数组）
    const payload = isProject
      ? parsed.boards
      : (Array.isArray(parsed) ? parsed : parsed.lanes)
    if (!Array.isArray(payload) || payload.length === 0) {
      message.error(isProject ? 'JSON 里没有 boards 数组（请选项目级导出的文件）'
        : 'JSON 里没有 lanes 数组')
      return
    }
    setImportBusy(true)
    try {
      if (isProject) {
        const res = await http.post<{ boards: number; lanes: number; todos: number }>(
          '/api/v1/project-board/import', { mode: importMode, boards: payload })
        message.success(`已导入 ${res?.boards ?? 0} 个看板 / ${res?.lanes ?? 0} 个阶段 / ${res?.todos ?? 0} 张卡片`)
      } else {
        const res = await http.post<{ lanes: number; todos: number }>(
          '/api/v1/board/import', { mode: importMode, lanes: payload })
        message.success(`已导入 ${res?.lanes ?? 0} 个阶段 / ${res?.todos ?? 0} 张卡片`)
      }
      setImportOpen(false)
      setImportText('')
      setImportName('')
      await load()
    } catch (cause) {
      showError(cause)
    } finally {
      setImportBusy(false)
    }
  }

  return (
    <Card
      title={<PageTitle text="看板" topic="board.view" />}
      // 看板**填满内容区**（不随内容增减而变）：外壳是 flex 列，用 flex:1 精确贴合，
      // 不再用 calc(100vh-96px) 猜外壳高度（S-177）。内容超出时在阶段内部滚动。
      style={{ flex: 1, minHeight: 0, display: 'flex', flexDirection: 'column' }}
      styles={{ body: { flex: 1, minHeight: 0, display: 'flex', flexDirection: 'column', overflow: 'hidden' } }}
      extra={
        <Space>
          <Checkbox checked={showArchived} onChange={(event) => setShowArchived(event.target.checked)}>
            显示已归档
          </Checkbox>
          <Button icon={<ReloadOutlined />} onClick={() => void load()} loading={loading}>
            刷新
          </Button>
          <Dropdown menu={{ items: [
            { key: 'workspace', label: '当前工作类型', onClick: () => void exportBoard() },
            ...(canViewProjectBoard
              ? [{ key: 'project', label: '整个项目（所有工作类型）', onClick: () => void exportProjectBoard() }]
              : []),
          ] }}>
            <Button>导出</Button>
          </Dropdown>
          {(canConfigure || canImportProjectBoard) && (
            <Button onClick={() => { setImportScope(canConfigure ? 'workspace' : 'project'); setImportOpen(true) }}>
              导入
            </Button>
          )}
          {canConfigure && (
            <Button onClick={() => void openShare()}>分享</Button>
          )}
          {canConfigure && (
            <Button onClick={() => setWebhookOpen(true)}>集成</Button>
          )}
          {canConfigure && (
            <Button icon={<SettingOutlined />} onClick={() => { setNewLaneName(''); setLaneManagerOpen(true) }}>
              管理阶段
            </Button>
          )}
          {canCreate && (
            <Button type="primary" icon={<PlusOutlined />} onClick={openCreate}>
              新建卡片
            </Button>
          )}
          {isAdmin && (
            <OptionDictEditor http={http} configKey="board.priority.options" fallback={DEFAULT_PRIORITIES} label="卡片优先级选项" onSaved={reloadPriorities} />
          )}
        </Space>
      }
    >
      {loading && lanes.length === 0 ? (
        <Spin description="正在加载看板…" style={{ display: 'block', marginTop: 80 }} />
      ) : lanes.length === 0 ? (
        <Empty image={Empty.PRESENTED_IMAGE_SIMPLE} description="该项目还没有阶段" />
      ) : (
        <div style={{ display: 'flex', gap: 12, overflowX: 'auto', alignItems: 'stretch', flex: 1, minHeight: 0, paddingBottom: 8 }}>
          {lanes.map((lane) => (
            <div
              key={lane.id}
              data-lane-id={lane.id}
              style={{
                minWidth: 280,
                width: 280,
                background: '#f5f5f5',
                borderRadius: 8,
                padding: 8,
                borderTop: `3px solid ${lane.color ?? '#d9d9d9'}`,
                display: 'flex',
                flexDirection: 'column',
                maxHeight: '100%',
              }}
              onDragOver={(event) => event.preventDefault()}
              onDrop={(event) => {
                event.preventDefault()
                if (draggingId.current === null) {
                  return
                }
                void moveTodo(draggingId.current, lane.id, (lane.todos ?? []).length)
                draggingId.current = null
              }}
            >
              <Space style={{ padding: '0 4px 8px', width: '100%', justifyContent: 'space-between' }}>
                <Space size={4}>
                  <Typography.Text strong>{lane.name}</Typography.Text>
                  {lane.isDone && <Tag color="green">完成</Tag>}
                </Space>
                <Space size={8}>
                  <Typography.Text type="secondary" style={{ fontSize: 12 }}>
                    {(lane.todos ?? []).length}
                    {lane.wipLimit ? ` / ${lane.wipLimit}` : ''}
                  </Typography.Text>
                  {canConfigure && (
                    <>
                      <EditOutlined
                        title="改阶段名"
                        style={{ color: '#999', fontSize: 12 }}
                        onClick={() => { setLaneName(lane.name); setRenamingLane(lane) }}
                      />
                      <Popconfirm
                        title={`删除阶段「${lane.name}」？`}
                        description="该阶段下的卡片会一并删除；完成阶段不可删。"
                        onConfirm={() => void deleteLane(lane.id)}
                      >
                        <DeleteOutlined title="删除" style={{ color: '#999', fontSize: 12 }} />
                      </Popconfirm>
                    </>
                  )}
                </Space>
              </Space>

              <div style={{ overflowY: 'auto', flex: 1, minHeight: 0 }}>
                {(lane.todos ?? []).map((todo, index) => (
                <div
                  key={todo.id}
                  data-todo-id={todo.id}
                  draggable={canMove}
                  onDragStart={() => { draggingId.current = todo.id }}
                  onDragOver={(event) => { event.preventDefault(); event.stopPropagation() }}
                  onDrop={(event) => {
                    event.preventDefault()
                    event.stopPropagation()
                    if (draggingId.current === null) {
                      return
                    }
                    void moveTodo(draggingId.current, lane.id, index)
                    draggingId.current = null
                  }}
                  onClick={() => openDetail(todo)}
                  style={{
                    background: '#fff',
                    borderRadius: 6,
                    padding: 8,
                    marginBottom: 8,
                    cursor: 'pointer',
                    boxShadow: '0 1px 2px rgba(0,0,0,0.06)',
                  }}
                >
                  <Space orientation="vertical" size={4} style={{ display: 'flex' }}>
                    <Typography.Text>{todo.title}</Typography.Text>
                    <Space size={4} wrap>
                      {todo.key ? (
                        <Typography.Text type="secondary" style={{ fontSize: 12 }} code>{todo.key}</Typography.Text>
                      ) : null}
                      {todo.priority ? (
                        <Tag color={PRIORITY_COLOR[todo.priority] ?? 'default'} style={{ fontSize: 12 }}>
                          {priorityOptions.find((option) => option.value === todo.priority)?.label ?? todo.priority}
                        </Tag>
                      ) : null}
                      {todo.assignee ? (
                        <Typography.Text type="secondary" style={{ fontSize: 12 }}>{todo.assignee}</Typography.Text>
                      ) : null}
                      {todo.archived ? <Tag color="default">已归档</Tag> : null}
                      {(todo.tags ?? []).map((tag) => (
                        <Tag key={tag} style={{ fontSize: 12 }}>{tag}</Tag>
                      ))}
                      {todo.worklogHours ? (
                        <Tag color="green" style={{ fontSize: 12 }}>⏱ {todo.worklogHours}h</Tag>
                      ) : null}
                      {todo.doneAt ? (
                        <Tooltip title={`完成时间：${todo.doneAt}`}>
                          <Tag color="cyan" style={{ fontSize: 12 }}>✓ {String(todo.doneAt).slice(0, 16)}</Tag>
                        </Tooltip>
                      ) : null}
                    </Space>
                    {todo.description ? (
                      <Typography.Text type="secondary" style={{ fontSize: 12 }} ellipsis>
                        {todo.description}
                      </Typography.Text>
                    ) : null}
                  </Space>
                </div>
              ))}

              {(lane.todos ?? []).length === 0 && (
                <Typography.Text type="secondary" style={{ fontSize: 12, padding: '0 4px' }}>
                  拖拽卡片到这里
                </Typography.Text>
              )}
              </div>
            </div>
          ))}
        </div>
      )}

      <Modal
        title={editingTodo ? `卡片 ${editingTodo.key ?? ''}` : '新建卡片'}
        open={creating || editingTodo !== null}
        onCancel={() => { setCreating(false); setEditingTodo(null) }}
        onOk={() => todoForm.submit()}
        width={680}
        destroyOnHidden
        footer={(_, { OkBtn, CancelBtn }) => (
          <Space style={{ width: '100%', justifyContent: 'space-between' }}>
            <span>
              {editingTodo && canArchive && (
                <Button type="link" onClick={() => void toggleArchive(editingTodo)}>
                  {editingTodo.archived ? '恢复' : '归档'}
                </Button>
              )}
              {editingTodo && canDelete && (
                <Popconfirm title="删除该卡片？" onConfirm={() => void deleteTodo(editingTodo)}>
                  <Button danger type="link">删除</Button>
                </Popconfirm>
              )}
            </span>
            <Space>
              <CancelBtn />
              <OkBtn />
            </Space>
          </Space>
        )}
      >
        <Form form={todoForm} layout="vertical" onFinish={submitTodo}>
          <Form.Item name="title" label="标题" rules={[{ required: true, message: '请输入标题' }]}>
            <Input autoFocus />
          </Form.Item>
          <Form.Item name="description" label="描述" getValueFromEvent={(value: string) => value}>
            <MarkdownEditor />
          </Form.Item>
          <Form.Item name="priority" label="优先级">
            <Select options={priorityOptions} />
          </Form.Item>
          <Form.Item name="assignee" label="指派给" extra="只能是项目成员">
            <Select
              allowClear
              placeholder="选择项目成员"
              options={members.map((member) => ({
                value: member.username,
                label: member.nickname ? `${member.nickname}（${member.username}）` : member.username,
              }))}
            />
          </Form.Item>
          <Form.Item name="tags" label="标签" extra="多个用逗号分隔">
            <Input placeholder="如 冒烟,回归" />
          </Form.Item>
        </Form>
        {editingTodo && (
          <TodoComments http={http} todoId={editingTodo.id} members={members} canComment={canComment} />
        )}
        {editingTodo && (
          <TodoWorklog http={http} todoId={editingTodo.id} canLog={canLog} />
        )}
      </Modal>

      <Modal
        title={renamingLane ? `重命名阶段「${renamingLane.name}」` : '重命名阶段'}
        open={renamingLane !== null}
        onCancel={() => setRenamingLane(null)}
        onOk={() => void renameLane()}
        destroyOnHidden
      >
        <Input
          autoFocus
          value={laneName}
          placeholder="阶段名称"
          onChange={(event) => setLaneName(event.target.value)}
          onPressEnter={() => void renameLane()}
        />
      </Modal>

      <Modal
        title="管理阶段"
        open={laneManagerOpen}
        onCancel={() => setLaneManagerOpen(false)}
        footer={<Button onClick={() => setLaneManagerOpen(false)}>关闭</Button>}
        width={560}
        destroyOnHidden
      >
        <Space orientation="vertical" size={12} style={{ display: 'flex' }}>
          <Typography.Text type="secondary" style={{ fontSize: 12 }}>
            阶段即看板列；顺序就是卡片从左到右的流转次序，**最后一段是「完成」阶段**（不可删，全看板有且只有一个）。
          </Typography.Text>

          {lanes.length === 0 ? (
            <Empty image={Empty.PRESENTED_IMAGE_SIMPLE} description="还没有阶段" />
          ) : (
            <Space orientation="vertical" size={8} style={{ display: 'flex' }}>
              {lanes.map((lane, index) => (
                <Space
                  key={lane.id}
                  style={{ display: 'flex', justifyContent: 'space-between', width: '100%' }}
                >
                  <Space size={6}>
                    <Typography.Text>{lane.name}</Typography.Text>
                    {lane.isDone && <Tag color="green">完成</Tag>}
                  </Space>
                  <Space size={2}>
                    <Button
                      size="small"
                      type="text"
                      title="上移"
                      icon={<ArrowUpOutlined />}
                      disabled={index === 0}
                      onClick={() => void moveLane(index, -1)}
                    />
                    <Button
                      size="small"
                      type="text"
                      title="下移"
                      icon={<ArrowDownOutlined />}
                      disabled={index === lanes.length - 1}
                      onClick={() => void moveLane(index, 1)}
                    />
                    <Button
                      size="small"
                      type="text"
                      title="改名"
                      icon={<EditOutlined />}
                      onClick={() => { setLaneName(lane.name); setRenamingLane(lane) }}
                    />
                    <Popconfirm
                      title={`删除阶段「${lane.name}」？`}
                      description="该阶段下的卡片会一并删除；完成阶段不可删。"
                      onConfirm={() => void deleteLane(lane.id)}
                    >
                      <Button size="small" type="text" danger title="删除" icon={<DeleteOutlined />} />
                    </Popconfirm>
                  </Space>
                </Space>
              ))}
            </Space>
          )}

          <Space.Compact style={{ width: '100%' }}>
            <Input
              value={newLaneName}
              placeholder="新阶段名称，如 待验证"
              onChange={(event) => setNewLaneName(event.target.value)}
              onPressEnter={() => void createLane()}
            />
            <Button type="primary" onClick={() => void createLane()}>添加阶段</Button>
          </Space.Compact>
        </Space>
      </Modal>

      <Modal
        title="分享看板"
        open={shareOpen}
        onCancel={() => setShareOpen(false)}
        footer={null}
        destroyOnHidden
      >
        <Space orientation="vertical" size={12} style={{ display: 'flex' }}>
          <Typography.Text type="secondary" style={{ fontSize: 12 }}>
            生成一个**只读**链接，未登录也能查看这个看板（阶段 + 卡片，不含评论 / 活动）。撤销后链接立即失效。
          </Typography.Text>
          {shareToken ? (
            <>
              <Typography.Paragraph copyable={{ text: shareUrl }} style={{ marginBottom: 0, wordBreak: 'break-all' }}>
                {shareUrl}
              </Typography.Paragraph>
              <Popconfirm title="撤销后该链接立即失效，确定？" onConfirm={() => void revokeShare()}>
                <Button danger loading={shareBusy}>撤销分享</Button>
              </Popconfirm>
            </>
          ) : (
            <Button type="primary" loading={shareBusy} onClick={() => void createShare()}>生成只读链接</Button>
          )}
        </Space>
      </Modal>

      <Modal
        title="导入看板"
        open={importOpen}
        onCancel={() => setImportOpen(false)}
        onOk={() => void importBoard()}
        okText="导入"
        confirmLoading={importBusy}
        destroyOnHidden
      >
        <Space orientation="vertical" size={12} style={{ display: 'flex' }}>
          <Typography.Text type="secondary" style={{ fontSize: 12 }}>
            选择「导出」产出的 JSON 文件。「合并」把阶段 / 卡片追加进来；「覆盖」会先清空该项目对应工作类型的看板再导入。
          </Typography.Text>
          <Space size={10}>
            <Typography.Text>范围</Typography.Text>
            <Select
              value={importScope} style={{ width: 220 }} onChange={(value) => setImportScope(value)}
              options={[
                { value: 'workspace', label: '当前工作类型' },
                ...(canImportProjectBoard
                  ? [{ value: 'project', label: '整个项目（所有工作类型）' }]
                  : []),
              ]}
            />
          </Space>
          <Space size={10}>
            <Typography.Text>模式</Typography.Text>
            <Select
              value={importMode} style={{ width: 220 }} onChange={(value) => setImportMode(value)}
              options={[
                { value: 'MERGE', label: '合并（追加，推荐）' },
                { value: 'REPLACE', label: '覆盖（先清空）' },
              ]}
            />
          </Space>
          <input
            type="file" accept=".json,application/json"
            onChange={(event) => { const file = event.target.files?.[0]; if (file) readImportFile(file) }}
          />
          {importName && <Typography.Text type="secondary" style={{ fontSize: 12 }}>已选：{importName}</Typography.Text>}
        </Space>
      </Modal>

      <WebhookModal http={http} open={webhookOpen} onClose={() => setWebhookOpen(false)} />
    </Card>
  )
}

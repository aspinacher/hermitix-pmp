import { useCallback, useEffect, useState } from 'react'
import { Badge, Button, Card, Drawer, Empty, Form, List, Modal, Popover, Space, Spin, Switch, Tabs, Tag, Tooltip, Typography, message } from 'antd'
import {
  BellOutlined, CarryOutOutlined, CheckOutlined, PushpinOutlined, ReloadOutlined, RightOutlined, SettingOutlined,
} from '@ant-design/icons'
import { useNavigate } from 'react-router-dom'
import { http } from '../api/http'
import { useProject } from '../project/ProjectContext'
import type { MyProject } from '../api/types'
import { showError } from '@hermitix-orbit/plugin-ui'

/**
 * 右上角工具区：**便签墙 / 消息通知 / 任务中心**（用户菜单之前）。
 *
 * <ul>
 *   <li><b>消息通知</b>（S-79）：站内消息中心——未读角标读 {@code GET /me/summary}，点开读
 *       {@code GET /me/messages}（单条 / 全部已读），并可按事件类别维护通知偏好；</li>
 *   <li><b>任务中心</b>：指派给我的待办（看板卡片 / 缺陷）与进行中的执行——即原右侧「工作台」悬浮条的内容，
 *       现在收进这里（悬浮条已移除，避免两处重复）。</li>
 * </ul>
 *
 * <p>「帮助中心 / 关于」不在这一排——它已收进**用户下拉菜单**（二级菜单，见 {@link UserMenu}），
 * 让顶栏更紧凑。</p>
 *
 * <p>数据来自各插件的「我的」接口（`/api/v1/me/todos`、`/api/v1/me/defects`、`/api/v1/me/executions`），
 * **跨工作空间**；某个插件没启用时对应接口 404，这里静默忽略。</p>
 */
interface WorkRef {
  projectId: number
  projectSlug: string
  projectName?: string
  systemId: number
  workType?: string
}

interface MyTodo extends WorkRef {
  id: number
  title: string
  priority?: string
  laneId: number
  doneLaneId?: number
  version?: number
}

interface MyDefect extends WorkRef {
  id: number
  title: string
  severity?: string
  status?: string
}

interface MyExecution extends WorkRef {
  id: number
  planId: number
  planName?: string
  status: string
  startTime?: string
}

/** 站内消息（S-79，`GET /me/messages` 行） */
interface MeMessage {
  id: number
  category: string
  title: string
  body?: string
  targetType?: string
  targetId?: string
  projectId?: number
  workType?: string
  readAt?: string
  createTime?: string
}

/** 事件类别目录项（`GET /notification-events`，通知插件提供；未装插件则空） */
interface EventOption {
  code: string
  label: string
}

/** 通知偏好行（用户 × 类别） */
interface MessagePref {
  category: string
  inapp: number | boolean
  email: number | boolean
}

export default function HeaderTools() {
  const navigate = useNavigate()
  const { setProject, setWorkType } = useProject()
  const [taskOpen, setTaskOpen] = useState(false)
  const [loading, setLoading] = useState(false)
  const [todos, setTodos] = useState<MyTodo[]>([])
  const [defects, setDefects] = useState<MyDefect[]>([])
  const [executions, setExecutions] = useState<MyExecution[]>([])
  const [unread, setUnread] = useState(0)
  const [messages, setMessages] = useState<MeMessage[]>([])
  const [messagesLoading, setMessagesLoading] = useState(false)
  const [prefOpen, setPrefOpen] = useState(false)
  const [eventOptions, setEventOptions] = useState<EventOption[]>([])
  const [prefs, setPrefs] = useState<Record<string, MessagePref>>({})
  const [savingPref, setSavingPref] = useState(false)
  const [prefForm] = Form.useForm()

  const load = useCallback(async () => {
    setLoading(true)
    try {
      const [todoRows, defectRows, executionRows, summary] = await Promise.all([
        http.get<MyTodo[]>('/api/v1/me/todos').catch(() => [] as MyTodo[]),
        http.get<MyDefect[]>('/api/v1/me/defects').catch(() => [] as MyDefect[]),
        http.get<MyExecution[]>('/api/v1/me/executions').catch(() => [] as MyExecution[]),
        http.get<{ unreadMessages: number }>('/api/v1/me/summary').catch(() => ({ unreadMessages: 0 })),
      ])
      setTodos(todoRows ?? [])
      setDefects(defectRows ?? [])
      setExecutions(executionRows ?? [])
      setUnread(summary?.unreadMessages ?? 0)
    } finally {
      setLoading(false)
    }
  }, [])

  useEffect(() => {
    void load()
  }, [load])

  /** 一键把卡片落到 Done 阶段 */
  async function completeTodo(todo: MyTodo) {
    if (!todo.doneLaneId) {
      message.warning('该项目还没有「完成」阶段')
      return
    }
    try {
      await http.patch(`/api/v1/projects/${todo.projectSlug}/${todo.workType}/todos/${todo.id}/move`, {
        laneId: todo.doneLaneId,
        rank: (todo.version ?? 1) * 1024,
        version: todo.version,
      })
      message.success('已标记完成')
      await load()
    } catch (cause) {
      showError(cause)
    }
  }

  /**
   * 跨工作空间跳转：**先切到该事项所属的项目 / 工作类型，再跳**。
   * 否则目标页会带着当前工作空间去请求，接口路径对不上（表现为"点了没反应/404"）。
   */
  function goTo(ref: WorkRef, path: string) {
    const project: MyProject = {
      id: ref.projectId,
      slug: ref.projectSlug,
      name: ref.projectName ?? ref.projectSlug,
      visibility: 'PUBLIC',
      systemId: ref.systemId,
    }
    setProject(project)
    if (ref.workType) {
      setWorkType(ref.workType)
    }
    navigate(path)
  }

  // ---- 消息中心（S-79）----

  const loadMessages = useCallback(async () => {
    setMessagesLoading(true)
    try {
      const page = await http.get<{ list: MeMessage[]; unread: number }>(
        '/api/v1/me/messages?filter=all&pageSize=20',
      )
      setMessages(page?.list ?? [])
      setUnread(page?.unread ?? 0)
    } catch (cause) {
      showError(cause)
    } finally {
      setMessagesLoading(false)
    }
  }, [])

  async function readMessage(msg: MeMessage) {
    if (msg.readAt) {
      return
    }
    try {
      const result = await http.post<{ unread: number }>(`/api/v1/me/messages/${msg.id}/read`)
      setUnread(result?.unread ?? 0)
      setMessages((rows) => rows.map((row) => (row.id === msg.id ? { ...row, readAt: 'now' } : row)))
    } catch (cause) {
      showError(cause)
    }
  }

  async function readAll() {
    try {
      await http.post('/api/v1/me/messages/read-all')
      setUnread(0)
      setMessages((rows) => rows.map((row) => ({ ...row, readAt: row.readAt ?? 'now' })))
    } catch (cause) {
      showError(cause)
    }
  }

  /** 打开通知偏好：类别目录来自通知插件（未装则空），叠加已存的用户覆盖。 */
  async function openPrefs() {
    try {
      const [catalog, saved] = await Promise.all([
        http.get<EventOption[]>('/api/v1/notification-events').catch(() => [] as EventOption[]),
        http.get<MessagePref[]>('/api/v1/me/message-preferences').catch(() => [] as MessagePref[]),
      ])
      setEventOptions(catalog ?? [])
      const map: Record<string, MessagePref> = {}
      for (const pref of saved ?? []) {
        map[pref.category] = pref
      }
      setPrefs(map)
      const values: Record<string, { inapp: boolean; email: boolean }> = {}
      for (const item of catalog ?? []) {
        const existing = map[item.code]
        values[item.code] = {
          inapp: existing ? Boolean(existing.inapp) : true,
          email: existing ? Boolean(existing.email) : false,
        }
      }
      prefForm.setFieldsValue(values)
      setPrefOpen(true)
    } catch (cause) {
      showError(cause)
    }
  }

  async function savePrefs() {
    setSavingPref(true)
    try {
      const values = prefForm.getFieldsValue() as Record<string, { inapp: boolean; email: boolean }>
      const preferences = Object.entries(values).map(([category, flags]) => ({
        category,
        inapp: flags.inapp,
        email: flags.email,
      }))
      await http.put('/api/v1/me/message-preferences', { preferences })
      message.success('通知偏好已保存')
      setPrefOpen(false)
    } catch (cause) {
      showError(cause)
    } finally {
      setSavingPref(false)
    }
  }

  const pendingCount = todos.length + defects.length

  const messagePanel = (
    <div style={{ width: 340 }}>
      <Space style={{ display: 'flex', justifyContent: 'space-between', marginBottom: 8 }}>
        <Button size="small" type="link" icon={<SettingOutlined />} onClick={() => void openPrefs()}>
          通知偏好
        </Button>
        <Button size="small" type="link" disabled={unread === 0} onClick={() => void readAll()}>
          全部已读
        </Button>
      </Space>
      <Spin spinning={messagesLoading}>
        {messages.length === 0 ? (
          <Empty image={Empty.PRESENTED_IMAGE_SIMPLE} description="暂无消息" />
        ) : (
          <List
            size="small"
            dataSource={messages}
            style={{ maxHeight: 360, overflow: 'auto' }}
            renderItem={(msg) => (
              <List.Item
                style={{ cursor: msg.readAt ? 'default' : 'pointer', opacity: msg.readAt ? 0.6 : 1 }}
                onClick={() => void readMessage(msg)}
              >
                <Space orientation="vertical" size={2} style={{ display: 'flex' }}>
                  <Space size={6} align="center">
                    {!msg.readAt && <Badge status="processing" />}
                    <Typography.Text strong={!msg.readAt}>{msg.title}</Typography.Text>
                    <Tag>{msg.category}</Tag>
                  </Space>
                  {msg.body ? (
                    <Typography.Text type="secondary" style={{ fontSize: 12 }}>{msg.body}</Typography.Text>
                  ) : null}
                  {msg.createTime ? (
                    <Typography.Text type="secondary" style={{ fontSize: 12 }}>{msg.createTime}</Typography.Text>
                  ) : null}
                </Space>
              </List.Item>
            )}
          />
        )}
      </Spin>
    </div>
  )

  const todoTab = (
    <Spin spinning={loading}>
      {todos.length === 0 && defects.length === 0 ? (
        <Empty image={Empty.PRESENTED_IMAGE_SIMPLE} description="没有待办" />
      ) : (
        <Space orientation="vertical" size={8} style={{ display: 'flex' }}>
          {todos.map((todo) => (
            <Card key={`t-${todo.id}`} size="small" hoverable styles={{ body: { padding: 10 } }} onClick={() => goTo(todo, '/board')}>
              <Space orientation="vertical" size={2} style={{ display: 'flex' }}>
                <Typography.Text>{todo.title}</Typography.Text>
                <Space size={4} wrap>
                  <Typography.Text type="secondary" style={{ fontSize: 12 }}>
                    {todo.projectName} · {todo.workType}
                  </Typography.Text>
                  {todo.priority ? <Tag color="orange">{todo.priority}</Tag> : null}
                  <Tooltip title="标记完成">
                    <Button
                      size="small"
                      type="text"
                      icon={<CheckOutlined />}
                      onClick={(event) => { event.stopPropagation(); void completeTodo(todo) }}
                    />
                  </Tooltip>
                </Space>
              </Space>
            </Card>
          ))}
          {defects.map((defect) => (
            <Card key={`d-${defect.id}`} size="small" hoverable styles={{ body: { padding: 10 } }} onClick={() => goTo(defect, `/defects/${defect.id}`)}>
              <Space orientation="vertical" size={2} style={{ display: 'flex' }}>
                <Typography.Text>{defect.title}</Typography.Text>
                <Space size={4} wrap>
                  <Typography.Text type="secondary" style={{ fontSize: 12 }}>
                    {defect.projectName} · {defect.workType}
                  </Typography.Text>
                  {defect.severity ? <Tag color="red">{defect.severity}</Tag> : null}
                  <Tag>{defect.status}</Tag>
                </Space>
              </Space>
            </Card>
          ))}
        </Space>
      )}
    </Spin>
  )

  const runningTab = (
    <Spin spinning={loading}>
      {executions.length === 0 ? (
        <Empty image={Empty.PRESENTED_IMAGE_SIMPLE} description="没有进行中的执行" />
      ) : (
        <List
          size="small"
          dataSource={executions}
          renderItem={(execution) => (
            <List.Item>
              <Space orientation="vertical" size={2} style={{ display: 'flex' }}>
                <Typography.Text>{execution.planName ?? `执行 #${execution.id}`}</Typography.Text>
                <Space size={4}>
                  <Typography.Text type="secondary" style={{ fontSize: 12 }}>{execution.projectName}</Typography.Text>
                  <Tag color="processing">执行中</Tag>
                  {execution.startTime ? (
                    <Typography.Text type="secondary" style={{ fontSize: 12 }}>{execution.startTime}</Typography.Text>
                  ) : null}
                </Space>
              </Space>
            </List.Item>
          )}
        />
      )}
    </Spin>
  )

  return (
    <Space size={4}>

      {/* 项目便签：个人 / 项目便签墙在**同一页**切换（跳到便签墙页）——名字与路由标题同口径 */}
      <Tooltip title="项目便签">
        <Button type="text" icon={<PushpinOutlined />} title="项目便签" onClick={() => navigate('/wall')} />
      </Tooltip>

      {/* 消息通知（S-79 站内消息中心） */}
      <Popover
        trigger="click"
        placement="bottomRight"
        title="消息通知"
        content={messagePanel}
        onOpenChange={(open) => { if (open) void loadMessages() }}
      >
        <Badge count={unread} size="small" offset={[-2, 2]}>
          <Button type="text" icon={<BellOutlined />} title="消息通知" />
        </Badge>
      </Popover>

      {/* 任务中心 */}
      <Tooltip title="任务中心">
        <Badge count={pendingCount} size="small" offset={[-4, 4]}>
          <Button type="text" icon={<CarryOutOutlined />} title="任务中心" onClick={() => { setTaskOpen(true); void load() }} />
        </Badge>
      </Tooltip>

      <Drawer
        title="任务中心"
        placement="right"
        width={380}
        open={taskOpen}
        onClose={() => setTaskOpen(false)}
        extra={
          <Space>
            <Tooltip title="刷新">
              <Button size="small" type="text" icon={<ReloadOutlined />} onClick={() => void load()} />
            </Tooltip>
            <Tooltip title="展开项目列表">
              <Button size="small" type="text" icon={<RightOutlined />} onClick={() => { setTaskOpen(false); navigate('/projects') }} />
            </Tooltip>
          </Space>
        }
      >
        <Tabs
          size="small"
          items={[
            {
              key: 'todo',
              label: (
                <Space size={4}>
                  <span>待办</span>
                  {pendingCount > 0 && <Badge count={pendingCount} size="small" />}
                </Space>
              ),
              children: todoTab,
            },
            {
              key: 'running',
              label: (
                <Space size={4}>
                  <span>进行中</span>
                  {executions.length > 0 && <Badge count={executions.length} size="small" color="blue" />}
                </Space>
              ),
              children: runningTab,
            },
          ]}
        />
      </Drawer>

      {/* 通知偏好（S-79）：类别 × 站内/邮件 开关 */}
      <Modal
        title="通知偏好"
        open={prefOpen}
        onCancel={() => setPrefOpen(false)}
        confirmLoading={savingPref}
        onOk={() => void savePrefs()}
        destroyOnHidden
      >
        {eventOptions.length === 0 ? (
          <Empty image={Empty.PRESENTED_IMAGE_SIMPLE} description="暂无可配置的事件类别（需启用通知插件）" />
        ) : (
          <Form form={prefForm} layout="vertical">
            {eventOptions.map((item) => (
              <Space key={item.code} style={{ display: 'flex', justifyContent: 'space-between' }} align="center">
                <Typography.Text>{item.label}</Typography.Text>
                <Space size={16}>
                  <Form.Item name={[item.code, 'inapp']} valuePropName="checked" noStyle>
                    <Switch checkedChildren="站内" unCheckedChildren="站内" />
                  </Form.Item>
                  <Form.Item name={[item.code, 'email']} valuePropName="checked" noStyle>
                    <Switch checkedChildren="邮件" unCheckedChildren="邮件" />
                  </Form.Item>
                </Space>
              </Space>
            ))}
          </Form>
        )}
      </Modal>
    </Space>
  )
}

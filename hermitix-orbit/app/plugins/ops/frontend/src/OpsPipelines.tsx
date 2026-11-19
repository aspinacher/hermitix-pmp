import { useCallback, useEffect, useState } from 'react'
import {
  Button, Card, Descriptions, Form, Input, InputNumber, Modal, Select, Space, Table, Tag, Typography, message,
} from 'antd'
import { DataTable, PageTitle, showError } from '@hermitix-orbit/plugin-ui'
import type { DataTableColumn } from '@hermitix-orbit/plugin-ui'
import type { PluginPageProps } from '@hermitix-orbit/plugin-ui'

/**
 * 编排（产品主线）。
 *
 * <p>一串按序执行的步骤，每步引用**动作库**里的一个 action、指向若干**目标机器**。
 * 在这一页即可：新建 / 编辑步骤、执行、看每次运行的逐步结果。</p>
 *
 * <p>本机步骤（target 是 LOCAL）同步跑完即出结果；执行机步骤下发后由那台机器的 agent
 * 领取执行并回传，运行状态在「运行明细」里刷新。</p>
 */
export interface Pipeline {
  id: number
  name: string
  description?: string
  /** JSON 字符串：[{actionId, actionName, seq, nodeId, tags, params, timeoutSec, onError, captureVar}] */
  steps?: string
  inputs?: string
}

export interface Step {
  seq: number
  actionId?: number
  actionName?: string
  nodeId?: number | null
  tags?: string
  params?: Record<string, string>
  timeoutSec?: number
  onError?: string
  captureVar?: string
}

/** 动作（编排页需要它的参数声明与命令模板，才能把「这一步要传什么」就地展开）。 */
export interface Action {
  id: number
  name: string
  kind: string
  command: string
  /** 参数声明 JSON 数组字符串：[{name, required, defaultValue}] */
  params?: string
}

/** 动作声明的一个参数（供步骤卡片渲染输入框）。 */
export interface ActionParam {
  name: string
  required?: boolean
  defaultValue?: string
}

/** 解析动作的参数声明；坏 JSON 回落空表（不阻断编排编辑）。 */
export function parseActionParams(raw?: string): ActionParam[] {
  if (!raw || !raw.trim()) {
    return []
  }
  try {
    const parsed = JSON.parse(raw) as unknown
    return Array.isArray(parsed)
      ? parsed.filter((item): item is ActionParam =>
          typeof item === 'object' && item !== null && typeof (item as ActionParam).name === 'string')
      : []
  } catch {
    return []
  }
}

/** 命令模板里出现、但参数声明没列的占位符——**这些填不到就会按字面发给执行机**。 */
export function undeclaredPlaceholders(command: string, declared: ActionParam[]): string[] {
  const names = new Set(declared.map((param) => param.name))
  const found = new Set<string>()
  for (const match of command.matchAll(/\{(\w+)\}/g)) {
    if (!names.has(match[1])) {
      found.add(match[1])
    }
  }
  return [...found]
}

export interface Run {
  id: number
  pipelineId: number
  status: string
  passed: number
  failed: number
  triggerBy?: string
  startTime?: string
  endTime?: string
  results?: string
}

export default function OpsPipelines(props: PluginPageProps) {
  const { http, hasPermission } = props
  // 写权限：`ops:pipeline`（VIEWER 只有 `ops:view`——不门控就会把「新建 / 执行 / 删除」暴露给只读用户）
  const canManage = hasPermission('ops:pipeline')
  const [rows, setRows] = useState<Pipeline[]>([])
  /** 动作要连 `command`/`params` 一起取——步骤卡片要按参数声明渲染输入框（S-188 问题 1/2） */
  const [actions, setActions] = useState<Action[]>([])
  const [nodes, setNodes] = useState<{ id: number; name: string; deviceType: string; tags?: string }[]>([])
  const [editing, setEditing] = useState<Pipeline | null>(null)
  const [open, setOpen] = useState(false)
  const [steps, setSteps] = useState<Step[]>([])
  const [detail, setDetail] = useState<Run | null>(null)
  const [form] = Form.useForm<Pipeline>()

  const load = useCallback(async () => {
    try {
      const [p, a, n] = await Promise.all([
        http.get<Pipeline[]>('/api/v1/ops/pipelines'),
        http.get<Action[]>('/api/v1/ops/actions'),
        http.get<{ id: number; name: string; deviceType: string; tags?: string }[]>('/api/v1/ops/nodes'),
      ])
      setRows(p ?? [])
      setActions(a ?? [])
      setNodes(n ?? [])
    } catch (error) {
      showError(error)
    }
  }, [http])

  useEffect(() => { void load() }, [load])

  const columns: DataTableColumn<Pipeline>[] = [
    { title: '名称', dataIndex: 'name', sortable: true, minWidth: 220 },
    { title: '说明', dataIndex: 'description', ellipsis: true, minWidth: 200 },
    {
      title: '步数', key: 'steps', width: 90,
      render: (_, row) => countSteps(row.steps),
    },
    {
      title: '操作', key: 'actions', width: 240, fixed: 'right',
      render: (_, row) => (
        <Space size={4}>
          {canManage && <Button type="link" onClick={() => void edit(row)}>编辑</Button>}
          {canManage && <Button type="link" onClick={() => execute(row)}>执行</Button>}
          <Button type="link" onClick={() => showRuns(row)}>运行历史</Button>
          {canManage && <Button type="link" danger onClick={() => remove(row.id)}>删除</Button>}
        </Space>
      ),
    },
  ]

  // S-298：表单填充改在**弹窗打开后**执行（useEffect 时序）——destroyOnHidden 下
  // 「先 setFieldsValue 再 setOpen」打的是未连接的 form 实例（antd 报警）。
  function create() {
    setEditing(null)
    setSteps([])
    setOpen(true)
  }

  /**
   * 编辑：**先取详情再开弹窗**。
   *
   * <p>列表接口不返回 `steps`（`pipeline.list` 只选基础列）——直接拿列表行开弹窗的话
   * `parseSteps(undefined)` 得空表，**一保存就把原有步骤全删了**（静默数据丢失）。
   * 这是「编排页完全没法用」的第二处：步数明明显示 3，点进去一步都没有。</p>
   */
  async function edit(row: Pipeline) {
    let detail = row
    try {
      detail = await http.get<Pipeline>(`/api/v1/ops/pipelines/${row.id}`)
    } catch (error) {
      showError(error)
      return
    }
    setEditing(detail)
    setSteps(parseSteps(detail.steps))
    setOpen(true)
  }

  useEffect(() => {
    if (!open) return
    if (editing) {
      form.setFieldsValue({ name: editing.name, description: editing.description })
    } else {
      form.resetFields()
    }
  }, [open, editing])

  async function save() {
    const values = await form.validateFields()
    // S-188：必填参数未填就拦下——否则命令里的 {param} 会按字面下发到执行机，
    // 炸在目标机上（且现象离这里很远），不如当场拦。
    const unfilled: string[] = []
    steps.forEach((step, index) => {
      const selected = actions.find((a) => a.id === step.actionId)
      if (!selected) {
        return
      }
      for (const param of parseActionParams(selected.params)) {
        if (param.required && !(step.params?.[param.name] ?? '').trim()) {
          unfilled.push(`第 ${index + 1} 步「${selected.name}」的 ${param.name}`)
        }
      }
    })
    if (unfilled.length > 0) {
      message.warning(`必填参数未填：${unfilled.join('；')}`)
      return
    }
    const payload = { ...values, steps: JSON.stringify(steps) }
    try {
      if (editing) {
        await http.put(`/api/v1/ops/pipelines/${editing.id}`, payload)
      } else {
        await http.post('/api/v1/ops/pipelines', payload)
      }
      message.success('已保存')
      setOpen(false)
      void load()
    } catch (error) {
      showError(error)
    }
  }

  async function execute(row: Pipeline) {
    try {
      const result = await http.post<{ runId: number; status: string }>(
        `/api/v1/ops/pipelines/${row.id}/run`,
        {},
      )
      message.success(`已触发执行：runId=${result.runId}`)
      void showRuns(row)
    } catch (error) {
      showError(error)
    }
  }

  async function remove(id: number) {
    try {
      await http.del(`/api/v1/ops/pipelines/${id}`)
      message.success('已删除')
      void load()
    } catch (error) {
      showError(error)
    }
  }

  const [history, setHistory] = useState<Run[]>([])
  const [historyOpen, setHistoryOpen] = useState(false)

  const showRuns = useCallback(async (row: Pipeline) => {
    try {
      const data = await http.get<Run[]>(`/api/v1/ops/pipelines/${row.id}/runs`)
      setHistory(data ?? [])
      setHistoryOpen(true)
    } catch (error) {
      showError(error)
    }
  }, [http])

  async function showRunDetail(run: Run) {
    try {
      const data = await http.get<Run>(`/api/v1/ops/runs/${run.id}`)
      setDetail(data)
    } catch (error) {
      showError(error)
    }
  }

  return (
    <>
      <Card
        title={<PageTitle text="编排" />}
        extra={canManage && <Button type="primary" onClick={create}>新建编排</Button>}
      >
        <DataTable
          tableKey="ops.pipelines"
          dataSource={rows}
          columns={columns}
          search={{ placeholder: '搜索编排名', localFields: ['name', 'description'] }}
        />
      </Card>

      {/* 编排编辑：名称 + 步骤列表 */}
      <Modal
        open={open}
        title={editing ? '编辑编排' : '新建编排'}
        onOk={save}
        onCancel={() => setOpen(false)}
        width={920}
        destroyOnHidden
      >
        <Form form={form} layout="vertical">
          <Form.Item name="name" label="名称" rules={[{ required: true, message: '必填' }]}>
            <Input placeholder="如：发布 Web 集群" />
          </Form.Item>
          <Form.Item name="description" label="说明">
            <Input.TextArea rows={2} />
          </Form.Item>
        </Form>

        <Space orientation="vertical" style={{ width: '100%' }}>
          <Space>
            <Button
              onClick={() => setSteps((prev) => [...prev, {
                seq: prev.length + 1, actionId: undefined, nodeId: null, timeoutSec: 300, onError: 'STOP',
              }])}
            >
              添加步骤
            </Button>
            {steps.length > 0 && (
              <Typography.Text type="secondary">
                共 {steps.length} 步；目标留空则按标签匹配，两者都空会执行失败
              </Typography.Text>
            )}
          </Space>
          {steps.map((step, index) => {
            const selected = actions.find((a) => a.id === step.actionId)
            const declared = parseActionParams(selected?.params)
            const missing = selected ? undeclaredPlaceholders(selected.command, declared) : []
            return (
            <Card key={index} size="small" title={`第 ${index + 1} 步`} extra={
              <Button type="link" danger onClick={() => setSteps((prev) => prev.filter((_, i) => i !== index))}>
                删除
              </Button>
            }>
              <Space wrap>
                <Select
                  style={{ width: 200 }}
                  placeholder="选择动作"
                  value={step.actionId}
                  options={actions.map((a) => ({ value: a.id, label: `${a.name}（${a.kind}）` }))}
                  onChange={(value) => setSteps((prev) => prev.map((s, i) => (i === index
                    ? { ...s, actionId: value, actionName: actions.find((a) => a.id === value)?.name, params: {} }
                    : s)))}
                />
                {/* **去动作库**：编排的每一步都引用一条动作，而动作**只能**在动作库里配
                 * （命令模板 / 参数声明 / 停止命令都在那儿）。
                 * 没有这个入口时，用户在编排里看到「选择动作」下拉却**找不到动作在哪配**——
                 * 那正是「找不到配置的地方」的由来（动作库没进左栏、页与页之间也没互跳）。
                 * 这里给出直达路径。 */}
                <Button type="link" size="small" onClick={() => props.navigate('/ops/actions')}>
                  去动作库
                </Button>
                <Select
                  style={{ width: 200 }}
                  placeholder="目标机器（单选）"
                  allowClear
                  value={step.nodeId ?? undefined}
                  options={nodes.map((n) => ({ value: n.id, label: n.name }))}
                  onChange={(value) => setSteps((prev) => prev.map((s, i) => (i === index
                    ? { ...s, nodeId: value ?? null } : s)))}
                />
                <Input
                  style={{ width: 160 }}
                  placeholder="或按标签匹配"
                  value={step.tags}
                  onChange={(event) => setSteps((prev) => prev.map((s, i) => (i === index
                    ? { ...s, tags: event.target.value } : s)))}
                />
                <InputNumber
                  style={{ width: 120 }}
                  addonAfter="秒"
                  value={step.timeoutSec}
                  onChange={(value) => setSteps((prev) => prev.map((s, i) => (i === index
                    ? { ...s, timeoutSec: value ?? 300 } : s)))}
                />
                <Select
                  style={{ width: 140 }}
                  value={step.onError}
                  options={[
                    { value: 'STOP', label: '失败则停' },
                    { value: 'CONTINUE', label: '失败继续' },
                  ]}
                  onChange={(value) => setSteps((prev) => prev.map((s, i) => (i === index
                    ? { ...s, onError: value } : s)))}
                />
                <Input
                  style={{ width: 160 }}
                  placeholder="捕获变量名（可选）"
                  value={step.captureVar}
                  onChange={(event) => setSteps((prev) => prev.map((s, i) => (i === index
                    ? { ...s, captureVar: event.target.value } : s)))}
                />
              </Space>

              {/* 命令模板 + 参数输入（S-188）：选中动作后就地展开「这一步在干什么、要传什么」——
                  不再跳去「运维动作」页猜，也不会出现「参数没处填、按字面发给执行机」 */}
              {selected && (
                <div style={{ marginTop: 8 }}>
                  <Typography.Paragraph type="secondary" style={{ fontSize: 12, marginBottom: 6 }}>
                    命令模板（只读）：<Typography.Text code>{selected.command}</Typography.Text>
                  </Typography.Paragraph>
                  {declared.length > 0 ? (
                    <Space wrap>
                      {declared.map((param) => {
                        const value = step.params?.[param.name] ?? param.defaultValue ?? ''
                        return (
                          <span key={param.name} style={{ display: 'inline-flex', alignItems: 'center', gap: 4 }}>
                            <Typography.Text style={{ fontSize: 12 }}>
                              {param.name}
                              {param.required && <Typography.Text type="danger"> *</Typography.Text>}
                            </Typography.Text>
                            <Input
                              style={{ width: 180 }}
                              placeholder={param.defaultValue || `{${param.name}}`}
                              value={value}
                              onChange={(event) => setSteps((prev) => prev.map((s, i) => (i === index
                                ? { ...s, params: { ...(s.params ?? {}), [param.name]: event.target.value } }
                                : s)))}
                            />
                          </span>
                        )
                      })}
                    </Space>
                  ) : (
                    <Typography.Text type="secondary" style={{ fontSize: 12 }}>
                      该动作未声明参数
                    </Typography.Text>
                  )}
                  {/* 声明了却漏填的必填项，就地提示——别留到执行机才炸 */}
                  {declared.some((param) => param.required && !(step.params?.[param.name] ?? '').trim()) && (
                    <div style={{ marginTop: 4 }}>
                      <Typography.Text type="danger" style={{ fontSize: 12 }}>
                        有必填参数未填：{declared.filter((param) => param.required && !(step.params?.[param.name] ?? '').trim())
                          .map((param) => param.name).join('、')}
                        ——不填则命令里的占位符会按字面下发
                      </Typography.Text>
                    </div>
                  )}
                  {missing.length > 0 && (
                    <div style={{ marginTop: 4 }}>
                      <Typography.Text type="warning" style={{ fontSize: 12 }}>
                        命令里还有未声明的占位符：{missing.join('、')}（该动作的参数声明不完整）
                      </Typography.Text>
                    </div>
                  )}
                </div>
              )}
            </Card>
            )
          })}
        </Space>
      </Modal>

      {/* 运行历史 */}
      <Modal
        open={historyOpen}
        title="运行历史"
        onCancel={() => setHistoryOpen(false)}
        footer={<Button onClick={() => setHistoryOpen(false)}>关闭</Button>}
        width={860}
      >
        <Table<Run>
          rowKey="id"
          dataSource={history}
          pagination={false}
          columns={[
            { title: 'runId', dataIndex: 'id', width: 90 },
            {
              title: '状态', dataIndex: 'status', width: 110,
              render: (status: string) => (
                <Tag color={status === 'SUCCESS' ? 'success' : status === 'RUNNING' ? 'processing' : 'red'}>
                  {status}
                </Tag>
              ),
            },
            { title: '通过', dataIndex: 'passed', width: 80 },
            { title: '失败', dataIndex: 'failed', width: 80 },
            { title: '触发人', dataIndex: 'triggerBy', width: 120, render: (v?: string) => v || '—' },
            { title: '开始', dataIndex: 'startTime', width: 180 },
            {
              title: '操作', key: 'op', width: 100,
              render: (_, run) => <Button type="link" onClick={() => showRunDetail(run)}>明细</Button>,
            },
          ]}
        />
      </Modal>

      {/* 单次运行明细 */}
      <Modal
        open={detail !== null}
        title={detail ? `运行 #${detail.id} 明细` : ''}
        onCancel={() => setDetail(null)}
        footer={<Button onClick={() => setDetail(null)}>关闭</Button>}
        width={960}
      >
        {detail && <RunDetail run={detail} />}
      </Modal>
    </>
  )
}

/** 解析内联的 steps JSON。 */
function parseSteps(raw?: string): Step[] {
  if (!raw) {
    return []
  }
  try {
    return JSON.parse(raw) as Step[]
  } catch {
    return []
  }
}

function countSteps(raw?: string): number {
  return parseSteps(raw).length
}

/** 一次运行的逐步结果（results 也是内联 JSON）。 */
function RunDetail({ run }: { run: Run }) {
  const steps = (() => {
    if (!run.results) {
      return []
    }
    try {
      return JSON.parse(run.results) as Array<Record<string, unknown>>
    } catch {
      return []
    }
  })()

  return (
    <>
      <Descriptions size="small" column={3} style={{ marginBottom: 12 }}>
        <Descriptions.Item label="状态">{run.status}</Descriptions.Item>
        <Descriptions.Item label="通过">{run.passed}</Descriptions.Item>
        <Descriptions.Item label="失败">{run.failed}</Descriptions.Item>
      </Descriptions>
      <Table
        rowKey={(row) => String(row.seq)}
        dataSource={steps}
        pagination={false}
        size="small"
        columns={[
          { title: '步', dataIndex: 'seq', width: 60 },
          { title: '动作', dataIndex: 'actionName', width: 160 },
          {
            title: '状态', dataIndex: 'status', width: 100,
            render: (status: string) => (
              <Tag color={
                status === 'SUCCESS' ? 'success'
                  : status === 'RUNNING' ? 'processing'
                    : status === 'PENDING' ? 'default' : 'red'
              }>
                {status}
              </Tag>
            ),
          },
          { title: '退出码', dataIndex: 'exitCode', width: 80, render: (v?: number) => v ?? '—' },
          {
            title: '输出', dataIndex: 'output',
            render: (output: string) => (
              <Typography.Paragraph style={{ marginBottom: 0, whiteSpace: 'pre-wrap' }}>
                {output ? output.slice(0, 800) : '—'}
              </Typography.Paragraph>
            ),
          },
        ]}
      />
    </>
  )
}

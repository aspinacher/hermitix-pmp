import { useCallback, useEffect, useMemo, useState } from 'react'
import { Button, Card, Drawer, Empty, Form, Input, Modal, Select, Space, Switch, Tag, Typography, message } from 'antd'
import { PageTitle, showError } from '@hermitix-orbit/plugin-ui'
import type { PluginPageProps } from '@hermitix-orbit/plugin-ui'

/**
 * 动作库（S-277 P2：模板卡片式）。
 *
 * <p>一个 action = 一段可复用的命令模板——**动作库是模板库，不是白名单**：
 * 编排步骤可以直接写自由脚本（S-277 P0），这里的卡片只是「少写一遍常用命令」的起点。</p>
 *
 * <p>卡片按**分类**分组展示：名称 / 用途 / 说明 / 命令 / 参数声明 / 被引用数——
 * 取代原先的裸表格（S-277 用户判「割裂的裸列表」）。编辑表单与被引用抽屉不变。</p>
 */
export interface Action {
  id: number
  name: string
  kind: string
  category?: string
  description?: string
  command: string
  stopCommand?: string
  /** 参数声明（JSON 数组字符串）：[{name, required, defaultValue}]——表单里用动态列表维护 */
  params?: string
  defaultPort?: number
  config?: string
  /** 使用示例（S-277 P2b）：Markdown 代码块——「从模板新建」时预填进新动作 */
  example?: string
  interpreter?: string
  artifactId?: number
  /** 内置标记（S-234）：1=平台随插件发布 ⇒ 模板源（S-277 P2b「从模板新建」只列它们） */
  builtin?: number
}

const KINDS = [
  { value: 'COMMAND', label: '命令' },
  { value: 'DEPLOY', label: '部署' },
  { value: 'CHECK', label: '检查' },
]

export default function OpsActions(props: PluginPageProps) {
  const { http, hasPermission } = props
  // 写权限：`ops:action`（VIEWER 只有 `ops:view`——不门控就把「新建 / 编辑 / 删除」暴露给只读用户）
  const canManage = hasPermission('ops:action')
  const [rows, setRows] = useState<Action[]>([])
  const [loading, setLoading] = useState(false)
  const [editing, setEditing] = useState<Action | null>(null)
  const [open, setOpen] = useState(false)
  const [keyword, setKeyword] = useState('')
  // 表单值 = Action + 一个 paramList（参数声明的列表形态，保存时才序列化成 `params` JSON 串）
  type ActionForm = Omit<Action, 'params'> & {
    paramList: { name: string; defaultValue?: string; required?: boolean }[]
  }
  const [form] = Form.useForm<ActionForm>()
  /** 编排清单（算「动作被谁引用」用）与当前正在查看引用的动作（S-188） */
  const [pipelines, setPipelines] = useState<{ id: number; name: string; steps?: string }[]>([])
  const [refTarget, setRefTarget] = useState<Action | null>(null)
  // S-277 P2b：「从模板新建」——内置动作当模板（模板值在弹窗打开后预填进新表单）
  const [templatePicking, setTemplatePicking] = useState(false)
  const [template, setTemplate] = useState<Action | null>(null)

  const load = useCallback(async () => {
    setLoading(true)
    try {
      // 编排一起取：动作页要显示「被哪几条编排引用」——改了内置动作却不知道影响谁，
      // 是「动作找不到在哪里定义」的背面（S-188）
      const [data, plans] = await Promise.all([
        http.get<Action[]>('/api/v1/ops/actions'),
        http.get<{ id: number; name: string; steps?: string }[]>('/api/v1/ops/pipelines').catch(() => []),
      ])
      setRows(data ?? [])
      setPipelines(plans ?? [])
    } catch (error) {
      showError(error)
    } finally {
      setLoading(false)
    }
  }, [http])

  useEffect(() => { void load() }, [load])

  // S-298：表单填充改在**弹窗打开后**执行（useEffect 时序 = afterOpen 的等效物）——
  // destroyOnHidden 关闭即卸载 Form，「先 setFieldsValue 再 setOpen」打的是未连接的 form 实例。
  useEffect(() => {
    if (!open) return
    if (editing) {
      form.setFieldsValue({ ...editing, paramList: toParamList(editing.params) })
    } else if (template) {
      // S-277 P2b：从模板新建——模板字段原样带过来，名称加「副本」后缀便于区分
      form.setFieldsValue({
        name: `${template.name} 副本`,
        kind: template.kind,
        category: template.category,
        description: template.description,
        command: template.command,
        stopCommand: template.stopCommand,
        example: template.example,
        interpreter: template.interpreter,
        artifactId: template.artifactId,
        defaultPort: template.defaultPort,
        config: template.config,
        paramList: toParamList(template.params),
      })
    } else {
      form.resetFields()
      form.setFieldsValue({ kind: 'COMMAND', paramList: [] })
    }
  }, [open, editing, template])

  /** 引用了该动作的编排清单。 */
  function referencing(actionId: number): { id: number; name: string }[] {
    const hit: { id: number; name: string }[] = []
    for (const plan of pipelines) {
      if (!plan.steps) {
        continue
      }
      try {
        const steps = JSON.parse(plan.steps) as { actionId?: number }[]
        if (Array.isArray(steps) && steps.some((step) => step.actionId === actionId)) {
          hit.push({ id: plan.id, name: plan.name })
        }
      } catch {
        // 坏 JSON 的编排不阻断列表
      }
    }
    return hit
  }

  /** 参数声明的 JSON 串 → 展示用的参数名清单（坏 JSON 当空表）。 */
  function paramNames(raw?: string): string[] {
    if (!raw || !raw.trim()) {
      return []
    }
    try {
      const parsed = JSON.parse(raw) as unknown
      if (!Array.isArray(parsed)) {
        return []
      }
      return parsed
        .filter((item): item is Record<string, unknown> =>
          typeof item === 'object' && item !== null && typeof item.name === 'string')
        .map((item) => String(item.name))
    } catch {
      return []
    }
  }

  const filtered = useMemo(() => {
    const kw = keyword.trim().toLowerCase()
    if (!kw) {
      return rows
    }
    return rows.filter((row) =>
      [row.name, row.command, row.description ?? '', row.category ?? '']
        .some((field) => field.toLowerCase().includes(kw)))
  }, [rows, keyword])

  /** 按分类分组（空分类归「未分类」），组内按名称排。 */
  const groups = useMemo(() => {
    const map = new Map<string, Action[]>()
    for (const row of filtered) {
      const key = row.category?.trim() || '未分类'
      const bucket = map.get(key) ?? []
      bucket.push(row)
      map.set(key, bucket)
    }
    return [...map.entries()]
      .map(([category, items]) => ({ category, items: items.sort((a, b) => a.name.localeCompare(b.name)) }))
      .sort((a, b) => a.category.localeCompare(b.category))
  }, [filtered])

  // 模板源：**内置动作**（builtin 行由平台随插件发布）
  const templates = useMemo(() => rows.filter((row) => row.builtin), [rows])

  // S-298：表单填充改在**弹窗打开后**执行（useEffect 时序 = afterOpen 的等效物）——
  // destroyOnHidden 关闭即卸载 Form，「先 setFieldsValue 再 setOpen」打的是未连接的 form 实例。
  // S-277 P2b：模板分支——选了模板按它预填（名称加「副本」后缀，其余原样带过来）。
  function create() {
    setEditing(null)
    setTemplate(null)
    setOpen(true)
  }

  function openFromTemplate(row: Action) {
    setTemplate(row)
    setEditing(null)
    setOpen(true)
    setTemplatePicking(false)
  }

  function edit(row: Action) {
    setEditing(row)
    setOpen(true)
  }

  /** 参数声明的 JSON 串 → 表单用的列表（坏 JSON 当空表，不让一条脏数据挡住编辑）。 */
  function toParamList(raw?: string): { name: string; defaultValue?: string; required?: boolean }[] {
    if (!raw || !raw.trim()) {
      return []
    }
    try {
      const parsed = JSON.parse(raw) as unknown
      if (!Array.isArray(parsed)) {
        return []
      }
      return parsed
        .filter((item): item is Record<string, unknown> =>
          typeof item === 'object' && item !== null && typeof item.name === 'string')
        .map((item) => ({
          name: String(item.name),
          defaultValue: item.defaultValue == null ? undefined : String(item.defaultValue),
          required: item.required === true,
        }))
    } catch {
      return []
    }
  }

  async function save() {
    const values = await form.validateFields()
    const { paramList, ...rest } = values
    // 表单列表 → 后端存的 JSON 串（字段名与后端契约一致）
    const payload = {
      ...rest,
      params: JSON.stringify((paramList ?? []).map((item) => ({
        name: item.name,
        required: item.required === true,
        ...(item.defaultValue ? { defaultValue: item.defaultValue } : {}),
      }))),
    }
    try {
      if (editing) {
        await http.put(`/api/v1/ops/actions/${editing.id}`, payload)
      } else {
        await http.post('/api/v1/ops/actions', payload)
      }
      message.success('已保存')
      setOpen(false)
      void load()
    } catch (error) {
      showError(error)
    }
  }

  async function remove(id: number) {
    try {
      await http.del(`/api/v1/ops/actions/${id}`)
      message.success('已删除')
      void load()
    } catch (error) {
      showError(error)
    }
  }

  return (
    <>
      <Card
        title={<PageTitle text="动作库" />}
        extra={(
          <Space>
            {/* **去编排**：动作是**给编排用的**——编排的每一步引用一条动作。
             * 动作库与编排两页之间**互跳**，用户从任一侧都能找到另一侧。 */}
            <Button onClick={() => props.navigate('/ops/pipelines')}>去编排</Button>
            {/* S-277 P2b：从模板新建——选一条内置动作，按它预填新表单（少抄一遍常用命令） */}
            {canManage && templates.length > 0 && (
              <Button onClick={() => setTemplatePicking(true)}>从模板新建</Button>
            )}
            {canManage && <Button type="primary" onClick={create}>新建动作</Button>}
          </Space>
        )}
      >
        <Typography.Paragraph type="secondary" style={{ marginBottom: 12 }}>
          动作是**起点模板**：从卡片快速把命令填进编排步骤；步骤也可以直接写自由脚本（动作库不是白名单——S-277）。
        </Typography.Paragraph>
        <Input.Search
          placeholder="搜索名称 / 命令 / 说明 / 分类"
          allowClear
          onSearch={setKeyword}
          onChange={(e) => setKeyword(e.target.value)}
          style={{ maxWidth: 420, marginBottom: 16 }}
        />
        {groups.map(({ category, items }) => (
          <div key={category} style={{ marginBottom: 20 }}>
            <Typography.Title level={5} style={{ marginBottom: 8 }}>
              {category} <Typography.Text type="secondary">（{items.length}）</Typography.Text>
            </Typography.Title>
            <div style={{ display: 'flex', flexWrap: 'wrap', gap: 12 }}>
              {items.map((row) => {
                const refs = referencing(row.id)
                const names = paramNames(row.params)
                return (
                  <Card
                    key={row.id}
                    size="small"
                    className="action-card"
                    title={row.name}
                    extra={<Tag>{KINDS.find((k) => k.value === row.kind)?.label ?? row.kind}</Tag>}
                    style={{ width: 380 }}
                  >
                    {row.description ? (
                      <Typography.Paragraph type="secondary" style={{ marginBottom: 6 }} ellipsis={{ rows: 2 }}>
                        {row.description}
                      </Typography.Paragraph>
                    ) : null}
                    {row.example && (
                      <Typography.Paragraph type="secondary" style={{ marginBottom: 6, fontSize: 12 }} ellipsis={{ rows: 2 }}>
                        示例：{row.example.replace(/\s+/g, ' ').slice(0, 90)}
                      </Typography.Paragraph>
                    )}
                    <Typography.Paragraph style={{ marginBottom: 6 }} ellipsis={{ rows: 2 }}>
                      <Typography.Text code style={{ fontSize: 12 }}>$ {row.command}</Typography.Text>
                    </Typography.Paragraph>
                    {names.length > 0 && (
                      <Typography.Paragraph type="secondary" style={{ marginBottom: 6, fontSize: 12 }}>
                        参数：{names.map((n) => `{${n}}`).join('  ')}
                      </Typography.Paragraph>
                    )}
                    <Space size={4} wrap>
                      {refs.length === 0 ? (
                        <Typography.Text type="secondary">未被引用</Typography.Text>
                      ) : (
                        <Button type="link" size="small" onClick={() => setRefTarget(row)}>
                          被 {refs.length} 条编排引用
                        </Button>
                      )}
                      {canManage && <Button type="link" size="small" onClick={() => edit(row)}>编辑</Button>}
                      {canManage && (
                        <Button type="link" size="small" danger onClick={() => remove(row.id)}>删除</Button>
                      )}
                    </Space>
                  </Card>
                )
              })}
            </div>
          </div>
        ))}
        {groups.length === 0 && (
          <Empty description={loading ? '加载中…' : '没有匹配的动作——新建一个，或清空搜索词'} />
        )}
      </Card>

      <Modal
        open={open}
        title={editing ? '编辑动作' : '新建动作'}
        onOk={save}
        onCancel={() => setOpen(false)}
        width={720}
        destroyOnHidden
      >
        <Form form={form} layout="vertical">
          <Form.Item name="name" label="名称" rules={[{ required: true, message: '必填' }]}>
            <Input placeholder="如：重启 nginx" />
          </Form.Item>
          <Form.Item name="kind" label="用途" rules={[{ required: true }]}>
            <Select options={KINDS} />
          </Form.Item>
          <Form.Item name="category" label="分类">
            <Input placeholder="如：Web 服务（可留空）" />
          </Form.Item>
          <Form.Item
            name="command"
            label="命令"
            extra="用 {参数名} 声明占位符，编排里按步骤填值；{{变量}} 引用上游步骤捕获的输出"
            rules={[{ required: true, message: '必填' }]}
          >
            <Input.TextArea rows={3} placeholder="systemctl restart nginx" />
          </Form.Item>
          <Form.Item name="stopCommand" label="停止命令" extra="仅「部署」类用它回滚">
            <Input placeholder="systemctl stop nginx" />
          </Form.Item>
          <Form.List name="paramList">
            {(fields, { add, remove }) => (
              <Form.Item label="参数声明" extra="编排里按每个参数渲染输入框；命令里用 {参数名} 引用">
                <Space orientation="vertical" style={{ width: '100%' }}>
                  {fields.map((field) => (
                    <Space key={field.key} align="start">
                      <Form.Item name={[field.name, 'name']} noStyle
                        rules={[{ required: true, message: '参数名必填' }]}>
                        <Input style={{ width: 180 }} placeholder="参数名（如 workDir）" />
                      </Form.Item>
                      <Form.Item name={[field.name, 'defaultValue']} noStyle>
                        <Input style={{ width: 220 }} placeholder="默认值（可留空）" />
                      </Form.Item>
                      <Form.Item name={[field.name, 'required']} noStyle valuePropName="checked">
                        <Switch checkedChildren="必填" unCheckedChildren="选填" />
                      </Form.Item>
                      <Button type="link" danger onClick={() => remove(field.name)}>删除</Button>
                    </Space>
                  ))}
                  <Button type="dashed" block onClick={() => add({ required: false })}>
                    + 添加参数
                  </Button>
                </Space>
              </Form.Item>
            )}
          </Form.List>
          <Form.Item name="defaultPort" label="默认端口" extra="仅「部署」类">
            <Input type="number" placeholder="8080" />
          </Form.Item>
          <Form.Item name="description" label="说明">
            <Input.TextArea rows={2} />
          </Form.Item>
          <Form.Item
            name="example"
            label="使用示例"
            extra="Markdown 代码块；「从模板新建」时随模板预填——示例是给人抄的，命令才是给机器跑的"
          >
            <Input.TextArea rows={4} placeholder={'```\n用法：在编排的步骤里选这条动作，按参数声明填值\n```'} />
          </Form.Item>
        </Form>
      </Modal>

      {/* S-277 P2b：模板挑选——内置动作清单，选中即以它预填新表单 */}
      <Modal
        open={templatePicking}
        title="从模板新建"
        onCancel={() => setTemplatePicking(false)}
        footer={null}
        width={640}
      >
        <Typography.Paragraph type="secondary">
          选一条内置动作当模板：命令 / 参数 / 示例原样带进新表单，改完保存即成自己的动作（内置那份不受影响）。
        </Typography.Paragraph>
        <Space orientation="vertical" style={{ width: '100%' }}>
          {templates.map((row) => (
            <Card key={row.id} size="small" title={row.name}
              extra={<Tag>{KINDS.find((k) => k.value === row.kind)?.label ?? row.kind}</Tag>}>
              <Typography.Paragraph ellipsis={{ rows: 1 }} style={{ marginBottom: 4 }}>
                <Typography.Text code style={{ fontSize: 12 }}>$ {row.command}</Typography.Text>
              </Typography.Paragraph>
              {row.example && (
                <Typography.Paragraph type="secondary" ellipsis={{ rows: 2 }} style={{ marginBottom: 4, fontSize: 12 }}>
                  示例：{row.example.replace(/\s+/g, ' ').slice(0, 80)}
                </Typography.Paragraph>
              )}
              <Button type="link" size="small" onClick={() => openFromTemplate(row)}>用它新建</Button>
            </Card>
          ))}
        </Space>
      </Modal>

      {/* 被谁引用（S-188）：内置动作是**数据行**、用户可改可删——改之前要能看到影响面 */}
      <Drawer
        open={refTarget !== null}
        title={`「${refTarget?.name ?? ''}」被这些编排引用`}
        onClose={() => setRefTarget(null)}
        width={480}
      >
        <Typography.Paragraph type="secondary">
          改了这条动作的命令或参数，下面每条编排的对应步骤都会跟着变。
        </Typography.Paragraph>
        <Space orientation="vertical" style={{ width: '100%' }}>
          {(refTarget ? referencing(refTarget.id) : []).map((plan) => (
            <Card key={plan.id} size="small">
              <Space>
                <Typography.Text strong>{plan.name}</Typography.Text>
                <Typography.Text type="secondary">#{plan.id}</Typography.Text>
              </Space>
            </Card>
          ))}
          {refTarget && referencing(refTarget.id).length === 0 && (
            <Typography.Text type="secondary">还没有编排用它——可以放心改或删</Typography.Text>
          )}
        </Space>
      </Drawer>
    </>
  )
}
import { useCallback, useEffect, useState } from 'react'
import {
  Button, Card, Form, Input, Modal, Popconfirm, Result, Select, Space, Tag, Typography, message,
} from 'antd'
import { PlusOutlined, ReloadOutlined } from '@ant-design/icons'
import { DataTable, MarkdownEditor, OptionDictEditor, useOptions, showError } from '@hermitix-orbit/plugin-ui'
import type { DataTableColumn } from '@hermitix-orbit/plugin-ui'
import { http } from '../api/http'
import { useAuth } from '../auth/AuthContext'
import { useProject } from '../project/ProjectContext'

/**
 * 项目**迭代**管理（宿主内置页面，挂在「项目管理」页签里）：项目级时间盒（也是版本 / Sprint）。
 *
 * <p>数据走内核 `sys_project_iteration`（`/api/v1/projects/{slug}/iterations`）。迭代用来把资源
 * （计划 / 测试记录 / 报告 / 缺陷）按时间盒归口，从而「按迭代看」。写接口要求 ADMIN 或项目 MAINTAINER。</p>
 */
interface Iteration {
  id: number
  name: string
  code?: string
  goal?: string
  startDate?: string
  endDate?: string
  status: string
  updateTime?: string
}

/** 状态码 → 标签颜色（未知码回落到默认色）；显示名由平台字典决定，见下。 */
const STATUS_COLOR: Record<string, string> = { PLANNED: 'blue', ACTIVE: 'processing', DONE: 'green', CANCELLED: 'default' }
/** 迭代状态显示名 / 顺序的内置默认（`值:显示名` 逗号串）；**状态码不变**（后端按码校验）。 */
const DEFAULT_ITERATION_STATUSES = 'PLANNED:计划中,ACTIVE:进行中,DONE:已完成,CANCELLED:已取消'

export default function ProjectIterations() {
  const { current } = useProject()
  const { isAdmin } = useAuth()
  const slug = current?.slug
  const [rows, setRows] = useState<Iteration[]>([])
  const [loading, setLoading] = useState(false)
  const [open, setOpen] = useState(false)
  const [editing, setEditing] = useState<Iteration | null>(null)
  const [form] = Form.useForm()
  const [saving, setSaving] = useState(false)
  const { options: statusOptions, reload: reloadStatuses } = useOptions(http, 'iteration.status.options', DEFAULT_ITERATION_STATUSES)

  const load = useCallback(async () => {
    if (!slug) {
      return
    }
    setLoading(true)
    try {
      setRows((await http.get<Iteration[]>(`/api/v1/projects/${slug}/iterations`)) ?? [])
    } catch (cause) {
      showError(cause)
    } finally {
      setLoading(false)
    }
  }, [slug])
  useEffect(() => { void load() }, [load])

  function openEditor(row?: Iteration) {
    setEditing(row ?? null)
    form.setFieldsValue(row ?? { name: '', status: 'PLANNED' })
    setOpen(true)
  }

  async function submit() {
    const values = await form.validateFields()
    setSaving(true)
    try {
      if (editing) {
        await http.put(`/api/v1/projects/${slug}/iterations/${editing.id}`, values)
      } else {
        await http.post(`/api/v1/projects/${slug}/iterations`, values)
      }
      message.success('已保存')
      setOpen(false)
      await load()
    } catch (cause) {
      showError(cause)
    } finally {
      setSaving(false)
    }
  }

  async function remove(row: Iteration) {
    try {
      await http.del(`/api/v1/projects/${slug}/iterations/${row.id}`)
      message.success('已删除')
      await load()
    } catch (cause) {
      showError(cause)
    }
  }

  if (!slug) {
    return <Result status="info" title="请先选择一个项目" subTitle="迭代是项目级的：在页头选好项目再来维护。" />
  }

  const columns: DataTableColumn<Iteration>[] = [
    {
      title: '迭代', dataIndex: 'name', ellipsis: true,
      render: (value: string, row) => (
        <Space size={8}>
          <Tag color={STATUS_COLOR[row.status] ?? 'default'}>{statusOptions.find((o) => o.value === row.status)?.label ?? row.status}</Tag>
          <Typography.Text strong>{value}</Typography.Text>
        </Space>
      ),
    },
    { title: '代号', dataIndex: 'code', width: 120, render: (value?: string) => value || '—' },
    { title: '开始', dataIndex: 'startDate', width: 150, sortable: true, render: (value?: string) => value || '—' },
    { title: '结束', dataIndex: 'endDate', width: 150, render: (value?: string) => value || '—' },
    { title: '目标', dataIndex: 'goal', ellipsis: true, render: (value?: string) => value || '—' },
    {
      title: '操作', key: 'actions', width: 130, resizable: false, alwaysShow: true,
      render: (_: unknown, row) => (
        <Space size={2}>
          <Button type="link" size="small" onClick={() => openEditor(row)}>编辑</Button>
          <Popconfirm title={`删除「${row.name}」？`} onConfirm={() => void remove(row)}>
            <Button type="link" size="small" danger>删除</Button>
          </Popconfirm>
        </Space>
      ),
    },
  ]

  return (
    <Card
      size="small"
      title="迭代"
      extra={(
        <Space>
          {isAdmin && (
            <OptionDictEditor
              http={http}
              configKey="iteration.status.options"
              fallback={DEFAULT_ITERATION_STATUSES}
              label="迭代状态显示名"
              onSaved={reloadStatuses}
            />
          )}
          <Button type="primary" icon={<PlusOutlined />} onClick={() => openEditor()}>新建迭代</Button>
          <Button icon={<ReloadOutlined />} onClick={() => void load()} loading={loading}>刷新</Button>
        </Space>
      )}
    >
      <DataTable<Iteration>
        tableKey="project.iterations" rowKey="id" size="small" columns={columns}
        dataSource={rows} loading={loading} pagination={false}
        search={{ placeholder: '搜索迭代名称 / 代号 / 目标', localFields: ['name', 'code', 'goal'] }}
      />

      <Modal
        title={editing ? `编辑迭代：${editing.name}` : '新建迭代'}
        open={open} onCancel={() => setOpen(false)} onOk={() => void submit()}
        confirmLoading={saving} width={640} destroyOnHidden
      >
        <Form form={form} layout="vertical">
          <Space size={12} style={{ display: 'flex' }}>
            <Form.Item name="name" label="名称" rules={[{ required: true, message: '请输入名称' }]} style={{ flex: 1 }}>
              <Input placeholder="如 2026-Q4 迭代一 / v1.2" />
            </Form.Item>
            <Form.Item name="code" label="代号" style={{ width: 160 }}>
              <Input placeholder="可选，如 v1.2" />
            </Form.Item>
            <Form.Item name="status" label="状态" style={{ width: 140 }}>
              <Select options={statusOptions} />
            </Form.Item>
          </Space>
          <Space size={12} style={{ display: 'flex' }}>
            <Form.Item name="startDate" label="开始日期" style={{ flex: 1 }}>
              <Input placeholder="2026-10-01" />
            </Form.Item>
            <Form.Item name="endDate" label="结束日期" style={{ flex: 1 }}>
              <Input placeholder="2026-10-31" />
            </Form.Item>
          </Space>
          <Form.Item name="goal" label="迭代目标" getValueFromEvent={(value: string) => value}><MarkdownEditor /></Form.Item>
        </Form>
      </Modal>
    </Card>
  )
}

import { useCallback, useEffect, useState } from 'react'
import { Button, Card, Form, Input, Modal, Popconfirm, Select, Space, Switch, Table, Tag, Typography, message } from 'antd'
import { PageTitle, showError } from '@hermitix-orbit/plugin-ui'
import type { PluginPageProps } from '@hermitix-orbit/plugin-ui'

/**
 * 缺陷类型管理（平台级字典，按**工作类型**分组——阶段 29 需求 6）。
 *
 * <p>不同工作类型各有自己的缺陷类型：新建/编辑缺陷时下拉按当前类型过滤；
 * 某类型首次打开自动种入默认类型（环境 / 应用 / 数据库 / 配置 / 其他）。
 * 「停用」= 从下拉候选里消失（老缺陷仍显示原值）；删除为软删。</p>
 */
export interface DefectCategory {
  id: number
  workType: string
  name: string
  color?: string
  orderIndex: number
  enabled: number
}

/** 工作类型码 → 中文名（与工作空间一致） */
const WORK_TYPE_LABEL: Record<string, string> = {
  functional: '功能测试',
  performance: '性能测试',
  automation: '自动化测试',
  security: '安全测试',
  frontend: '前端测试',
  chaos: '混沌测试',
  replay: '流量回放测试',
  precise: '精准测试',
}

/** 缺陷类型可配的颜色（antd 标签色名）；不选 = 默认灰 */
const CATEGORY_COLORS = ['default', 'red', 'volcano', 'orange', 'gold', 'green', 'cyan', 'blue', 'geekblue', 'purple']

export default function DefectCategories({ http, hasPermission, workType }: PluginPageProps) {
  const [rows, setRows] = useState<DefectCategory[]>([])
  const [loading, setLoading] = useState(false)
  const [open, setOpen] = useState(false)
  const [editing, setEditing] = useState<DefectCategory | null>(null)
  const [saving, setSaving] = useState(false)
  /** 管理页看哪个工作类型的字典：默认跟随当前工作空间，可切 */
  const [activeType, setActiveType] = useState<string>(workType ?? 'functional')
  const [form] = Form.useForm()

  const canManage = hasPermission('defect:manage')

  const load = useCallback(async () => {
    setLoading(true)
    try {
      const data = await http.get<DefectCategory[]>('/api/v1/defect-categories', { workType: activeType })
      setRows(data ?? [])
    } catch (cause) {
      showError(cause)
    } finally {
      setLoading(false)
    }
  }, [http, activeType])

  useEffect(() => {
    void load()
  }, [load])

  useEffect(() => {
    if (!open) return
    if (editing) {
      form.setFieldsValue({ name: editing.name, color: editing.color, orderIndex: editing.orderIndex, enabled: editing.enabled === 1 })
    } else {
      form.resetFields()
      form.setFieldsValue({ workType: activeType, enabled: true })
    }
  }, [open, editing])

  // S-298：表单填充改在**弹窗打开后**执行（useEffect 时序）——destroyOnHidden 下
  // 「先 setFieldsValue 再 setOpen」打的是未连接的 form 实例（antd 报警）。
  function openCreate() {
    setEditing(null)
    setOpen(true)
  }

  function openEdit(row: DefectCategory) {
    setEditing(row)
    setOpen(true)
  }

  async function submit(values: Record<string, unknown>) {
    setSaving(true)
    try {
      const body = { ...values, workType: editing ? editing.workType : (values.workType as string) || activeType }
      if (editing) {
        await http.put(`/api/v1/defect-categories/${editing.id}`, body)
        message.success('缺陷类型已更新')
      } else {
        await http.post('/api/v1/defect-categories', body)
        message.success('缺陷类型已创建')
      }
      setOpen(false)
      setEditing(null)
      await load()
    } catch (cause) {
      showError(cause)
    } finally {
      setSaving(false)
    }
  }

  async function remove(row: DefectCategory) {
    try {
      await http.del(`/api/v1/defect-categories/${row.id}`)
      message.success('缺陷类型已删除')
      await load()
    } catch (cause) {
      showError(cause)
    }
  }

  return (
    <Card
      title={<PageTitle text="缺陷类型管理" topic="defect.categories" />}
      extra={
        <Space>
          <Select
            value={activeType}
            style={{ width: 160 }}
            onChange={(value) => setActiveType(value)}
            options={Object.entries(WORK_TYPE_LABEL).map(([value, label]) => ({ value, label }))}
          />
          {canManage && <Button type="primary" onClick={openCreate}>新建类型</Button>}
        </Space>
      }
    >
      <Typography.Paragraph type="secondary" style={{ marginBottom: 12 }}>
        缺陷类型按工作类型分组：新建 / 编辑缺陷时的类型下拉只列当前工作类型的可用项。
        停用只是从候选里隐藏，老缺陷仍显示原值。
      </Typography.Paragraph>
      <Table
        rowKey="id"
        loading={loading}
        dataSource={rows}
        pagination={false}
        columns={[
          {
            title: '缺陷类型',
            dataIndex: 'name',
            render: (name: string, row) => (
              <Space>
                <Tag color={row.color ?? 'default'}>{name}</Tag>
                {row.enabled === 0 && <Tag>已停用</Tag>}
              </Space>
            ),
          },
          { title: '所属工作类型', dataIndex: 'workType', width: 130, render: (value: string) => WORK_TYPE_LABEL[value] ?? value },
          { title: '排序', dataIndex: 'orderIndex', width: 80 },
          { title: '状态', dataIndex: 'enabled', width: 90, render: (value: number) => (value === 1 ? '启用' : '停用') },
          {
            title: '操作',
            key: 'actions',
            width: 150,
            render: (_, row) =>
              canManage ? (
                <Space size={4}>
                  <Button type="link" onClick={() => openEdit(row)}>编辑</Button>
                  <Popconfirm title="删除该缺陷类型？" onConfirm={() => void remove(row)}>
                    <Button type="link" danger>删除</Button>
                  </Popconfirm>
                </Space>
              ) : (
                <Typography.Text type="secondary">—</Typography.Text>
              ),
          },
        ]}
      />

      <Modal
        title={editing ? `编辑缺陷类型「${editing.name}」` : '新建缺陷类型'}
        open={open}
        onCancel={() => {
          setOpen(false)
          setEditing(null)
        }}
        confirmLoading={saving}
        onOk={() => form.submit()}
        destroyOnHidden
      >
        <Form form={form} layout="vertical" onFinish={submit}>
          {!editing && (
            <Form.Item name="workType" label="所属工作类型" rules={[{ required: true, message: '请选择工作类型' }]}>
              <Select
                id="workType" disabled
                options={Object.entries(WORK_TYPE_LABEL).map(([value, label]) => ({ value, label }))}
              />
            </Form.Item>
          )}
          <Form.Item name="name" label="类型名称" rules={[{ required: true, message: '请输入类型名称' }]}>
            <Input id="name" placeholder="如：环境 / 应用 / 数据库" />
          </Form.Item>
          <Form.Item name="color" label="标签颜色">
            <Select id="color" allowClear placeholder="默认" options={CATEGORY_COLORS.map((c) => ({ value: c, label: c }))} />
          </Form.Item>
          <Form.Item name="orderIndex" label="排序（小的在前）" initialValue={0}>
            <Select id="orderIndex" options={[...Array(10).keys()].map((n) => ({ value: n, label: String(n) }))} />
          </Form.Item>
          <Form.Item name="enabled" label="启用（停用后不再出现在缺陷下拉里）" valuePropName="checked">
            <Switch id="enabled" />
          </Form.Item>
        </Form>
      </Modal>
    </Card>
  )
}

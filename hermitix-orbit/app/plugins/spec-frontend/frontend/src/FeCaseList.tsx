import { useCallback, useEffect, useState } from 'react'
import { Button, Card, Form, Input, InputNumber, Modal, Popconfirm, Space, Tag, Typography, message } from 'antd'
import { DataTable, MarkdownEditor, PageTitle, showError } from '@hermitix-orbit/plugin-ui'
import type { DataTableColumn } from '@hermitix-orbit/plugin-ui'
import type { PageData, PluginPageProps } from '@hermitix-orbit/plugin-ui'

/** 前端用例（按工作类型拆分的模块；请求由宿主按当前工作空间自动隔离）。 */
interface Row {
  id: number
  name: string
  description?: string
  module?: string
  tags?: string[]
  [key: string]: unknown
}

/** 该类型特有字段 */
const EXTRA_FIELDS: { name: string; label: string; placeholder: string; type: 'text' | 'number' }[] =
  [
  {
    "name": "browser",
    "label": "浏览器",
    "placeholder": "如 chrome / safari",
    "type": "text"
  },
  {
    "name": "pagePath",
    "label": "页面路径",
    "placeholder": "如 /login",
    "type": "text"
  },
  {
    "name": "viewport",
    "label": "视口",
    "placeholder": "如 1440x900",
    "type": "text"
  }
]

export default function FeCaseList({ http, hasPermission, user }: PluginPageProps) {
  const [rows, setRows] = useState<Row[]>([])
  const [total, setTotal] = useState(0)
  const [pageNum, setPageNum] = useState(1)
  const [pageSize, setPageSize] = useState(20)
  const [keyword, setKeyword] = useState('')
  const [loading, setLoading] = useState(false)
  const [open, setOpen] = useState(false)
  const [editing, setEditing] = useState<Row | null>(null)
  const [saving, setSaving] = useState(false)
  const [form] = Form.useForm()

  const canCreate = hasPermission('fecase:create')
  const canEdit = hasPermission('fecase:edit')
  const canDelete = hasPermission('fecase:delete')
  // T-3：批量删除的选中集（只给可删域；不做批量改状态）
  const [selectedIds, setSelectedIds] = useState<number[]>([])

  const load = useCallback(async () => {
    setLoading(true)
    try {
      const page = await http.get<PageData<Row>>('/api/v1/fecases', {
        pageNum,
        pageSize,
        keyword: keyword || undefined,
      })
      setRows(page.list ?? [])
      setTotal(page.total ?? 0)
    } finally {
      setLoading(false)
    }
  }, [http, pageNum, pageSize, keyword])

  useEffect(() => {
    void load()
  }, [load])

  function openCreate() {
    form.resetFields()
    setEditing(null)
    setOpen(true)
  }

  function openEdit(row: Row) {
    form.resetFields()
    const values: Record<string, unknown> = {
      name: row.name,
      description: row.description,
      module: row.module,
      tags: (row.tags ?? []).join(','),
    }
    EXTRA_FIELDS.forEach((field) => {
      values[field.name] = row[field.name]
    })
    form.setFieldsValue(values)
    setEditing(row)
    setOpen(true)
  }

  async function submit(values: Record<string, unknown>) {
    setSaving(true)
    try {
      const tags = ((values.tags as string) ?? '').split(',').map((t) => t.trim()).filter(Boolean)
      const payload = { ...values, tags }
      if (editing) {
        await http.put(`/api/v1/fecases/${editing.id}`, payload)
        message.success('已更新')
      } else {
        await http.post('/api/v1/fecases', payload)
        message.success('已创建')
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

  async function remove(row: Row) {
    try {
      await http.del(`/api/v1/fecases/${row.id}`)
      message.success('已删除')
      await load()
    } catch (cause) {
      showError(cause)
    }
  }

  /** T-3 批量删除：逐条删（无批量端点），allSettled 兜底——部分失败也如实报数 */
  async function batchRemove() {
    const results = await Promise.allSettled(selectedIds.map((id) => http.del(`/api/v1/fecases/${id}`)))
    const ok = results.filter((r) => r.status === 'fulfilled').length
    const fail = results.length - ok
    message.success(`已删除 ${ok} 条${fail > 0 ? `，失败 ${fail} 条` : ''}`)
    setSelectedIds([])
    await load()
  }

  const columns: DataTableColumn<Row>[] = [
    { title: '名称', dataIndex: 'name', sortable: true, render: (value: string) => <Typography.Text strong>{value}</Typography.Text> },
    ...EXTRA_FIELDS.map((field) => ({
      title: field.label,
      dataIndex: field.name,
      width: 150,
      render: (value: unknown) => (value === null || value === undefined || value === '' ? '—' : String(value)),
    })),
    { title: '模块', dataIndex: 'module', sortable: true, width: 140, render: (value?: string) => value || '—' },
    { title: '描述', dataIndex: 'description', ellipsis: true, minWidth: 200 },
    {
      title: '标签',
      dataIndex: 'tags', sortable: true,
      width: 180,
      render: (tags?: string[]) =>
        (tags ?? []).length ? (
          <Space size={4} wrap>
            {tags!.map((tag) => (
              <Tag key={tag}>{tag}</Tag>
            ))}
          </Space>
        ) : (
          '—'
        ),
    },
    ...(canEdit || canDelete
      ? [
          {
            title: '操作',
            key: 'actions',
            width: 130,
            render: (_: unknown, row: Row) => (
              <Space size={4}>
                {canEdit && <Button type="link" onClick={() => openEdit(row)}>编辑</Button>}
                {canDelete && (
                  <Popconfirm title="删除该记录？" onConfirm={() => void remove(row)}>
                    <Button type="link" danger>删除</Button>
                  </Popconfirm>
                )}
              </Space>
            ),
          },
        ]
      : []),
  ]

  return (
    <Card
      title={<PageTitle text="前端用例" topic="spec-frontend.list" />}
      extra={
        <Space>
          <Input.Search
            allowClear
            placeholder="搜索名称 / 描述"
            style={{ width: 240 }}
            onSearch={(value) => {
              setPageNum(1)
              setKeyword(value.trim())
            }}
          />
          {canDelete && selectedIds.length > 0 && (
            <Popconfirm title={`确认删除选中的 ${selectedIds.length} 条？`} onConfirm={() => void batchRemove()}>
              <Button danger>批量删除（{selectedIds.length}）</Button>
            </Popconfirm>
          )}
          {canCreate && <Button type="primary" onClick={openCreate}>新建</Button>}
        </Space>
      }
    >
      <DataTable tableKey="frontend.fecases" user={user}
        rowKey="id"
        rowSelection={canDelete ? { selectedRowKeys: selectedIds, onChange: (keys) => setSelectedIds(keys as number[]) } : undefined}
        size="small"
        columns={columns}
        dataSource={rows}
        loading={loading}
        pagination={{
          current: pageNum,
          pageSize,
          total,
          showSizeChanger: false,
          showTotal: (count) => `共 ${count} 条`,
          onChange: (page, size) => {
            setPageNum(page)
            setPageSize(size)
          },
        }}
      />

      <Modal
        title={editing ? '编辑' : '新建'}
        open={open}
        onCancel={() => {
          setOpen(false)
          setEditing(null)
        }}
        confirmLoading={saving}
        onOk={() => form.submit()}
        width={820}
        destroyOnHidden
      >
        <Form form={form} layout="vertical" onFinish={submit}>
          <Form.Item name="name" label="名称" rules={[{ required: true, message: '请输入名称' }]}>
            <Input autoFocus />
          </Form.Item>
          <Form.Item name="description" label="描述" getValueFromEvent={(value: string) => value}>
            <MarkdownEditor />
          </Form.Item>
          {EXTRA_FIELDS.map((field) => (
            <Form.Item key={field.name} name={field.name} label={field.label}>
              {field.type === 'number' ? (
                <InputNumber style={{ width: '100%' }} />
              ) : (
                <Input placeholder={field.placeholder} />
              )}
            </Form.Item>
          ))}
          <Form.Item name="module" label="模块">
            <Input />
          </Form.Item>
          <Form.Item name="tags" label="标签" extra="多个用逗号分隔">
            <Input placeholder="如 冒烟,回归" />
          </Form.Item>
        </Form>
      </Modal>
    </Card>
  )
}

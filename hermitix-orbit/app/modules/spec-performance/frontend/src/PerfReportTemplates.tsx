import { useCallback, useEffect, useState } from 'react'
import { Button, Card, Form, Input, Modal, Popconfirm, Space, Tag, Typography, message } from 'antd'
import { DeleteOutlined, EditOutlined, PlusOutlined, ReloadOutlined } from '@ant-design/icons'
import { DataTable, MarkdownEditor, PageTitle, showError } from '@hermitix-orbit/plugin-ui'
import type { DataTableColumn } from '@hermitix-orbit/plugin-ui'
import type { PluginPageProps } from '@hermitix-orbit/plugin-ui'

/**
 * 性能测试 → **报告模板**（`/perf/report-templates`）。
 *
 * <p>按**作用域**（功能 / 性能 / 安全…）配报告正文模板，`{{占位符}}` 在生成正式报告时替换。
 * 生成取该作用域**最新一条**；没有则用内置版式（见后端 {@code ExecutionReportDoc}）。</p>
 *
 * <p><b>为什么补这个页</b>：这组接口（`GET/POST/DELETE …/report-templates`）一直有、表也在，
 * 却**没有任何页面**——S-125 曾在测试记录页挪掉「报告模板」按钮后留了句「它的家待定」。
 * 现在给它一个家：独立子页，入口放测试记录页工具条（S-192 补缺）。</p>
 */
interface ReportTemplate {
  id: number
  name: string
  scope?: string
  body?: string
  format?: string
  createTime?: string
  updateTime?: string
}

export default function PerfReportTemplates({ http, hasPermission, user }: PluginPageProps) {
  const canManage = hasPermission('scenario:manage')
  // T-3 第四批：批量删除选中集（同前三批模式）
  const [selectedIds, setSelectedIds] = useState<number[]>([])
  const [rows, setRows] = useState<ReportTemplate[]>([])
  const [loading, setLoading] = useState(false)
  const [open, setOpen] = useState(false)
  const [editing, setEditing] = useState<ReportTemplate | null>(null)
  const [saving, setSaving] = useState(false)
  const [form] = Form.useForm()

  const load = useCallback(async () => {
    setLoading(true)
    try {
      setRows((await http.get<ReportTemplate[]>('/api/v1/report-templates')) ?? [])
    } catch (cause) {
      showError(cause)
    } finally {
      setLoading(false)
    }
  }, [http])

  useEffect(() => { void load() }, [load])

  function openCreate() {
    form.resetFields()
    setEditing(null)
    setOpen(true)
  }
  function openEdit(row: ReportTemplate) {
    form.resetFields()
    form.setFieldsValue(row)
    setEditing(row)
    setOpen(true)
  }
  async function submit(values: Record<string, unknown>) {
    setSaving(true)
    try {
      // POST 带 id 即改、不带即新增（后端如此）；格式固定 MARKDOWN（生成只出 Markdown）
      await http.post('/api/v1/report-templates', { ...values, id: editing?.id, format: 'MARKDOWN' })
      message.success('已保存报告模板')
      setOpen(false)
      await load()
    } catch (cause) {
      showError(cause)
    } finally {
      setSaving(false)
    }
  }
  async function remove(row: ReportTemplate) {
    try {
      await http.del(`/api/v1/report-templates?id=${row.id}`)
      message.success('已删除')
      await load()
    } catch (cause) {
      showError(cause)
    }
  }

  /** T-3 批量删除：逐条删（无批量端点），allSettled 兜底——部分失败也如实报数 */
  async function batchRemove() {
    const results = await Promise.allSettled(selectedIds.map((id) => http.del(`/api/v1/report-templates?id=${id}`)))
    const ok = results.filter((r) => r.status === 'fulfilled').length
    const fail = results.length - ok
    message.success(`已删除 ${ok} 个模板${fail > 0 ? `，失败 ${fail} 个` : ''}`)
    setSelectedIds([])
    await load()
  }

  const columns: DataTableColumn<ReportTemplate>[] = [
    { title: '模板名称', dataIndex: 'name', width: 260, sortable: true },
    {
      title: '作用域', dataIndex: 'scope', width: 140, sortable: true,
      render: (value?: string) => <Tag color="blue">{value || '性能'}</Tag>,
    },
    { title: '格式', dataIndex: 'format', width: 120, render: (value?: string) => value || 'MARKDOWN' },
    { title: '更新时间', dataIndex: 'updateTime', width: 180, sortable: true, render: (value?: string) => value || '—' },
    {
      title: '操作', key: 'actions', width: 150, fixed: 'right' as const, resizable: false, alwaysShow: true,
      render: (_: unknown, row: ReportTemplate) => (
        <Space size={4}>
          <Button type="link" icon={<EditOutlined />} onClick={() => openEdit(row)}>
            {canManage ? '编辑' : '查看'}
          </Button>
          {canManage && (
            <Popconfirm title={`删除模板「${row.name}」？`} onConfirm={() => void remove(row)}>
              <Button type="link" danger icon={<DeleteOutlined />} />
            </Popconfirm>
          )}
        </Space>
      ),
    },
  ]

  return (
    <Card
      title={<PageTitle text="报告模板" topic="spec-performance.reportTemplates" />}
      extra={(
        <Space>
          <Button icon={<ReloadOutlined />} onClick={() => void load()} loading={loading}>刷新</Button>
          {canManage && selectedIds.length > 0 && (
            <Popconfirm title={`确认删除选中的 ${selectedIds.length} 个模板？`} onConfirm={() => void batchRemove()}>
              <Button danger>批量删除（{selectedIds.length}）</Button>
            </Popconfirm>
          )}
          {canManage && (
            <Button type="primary" icon={<PlusOutlined />} onClick={openCreate}>新建模板</Button>
          )}
        </Space>
      )}
    >
      <Typography.Paragraph type="secondary" style={{ fontSize: 12 }}>
        按**作用域**（功能 / 性能 / 安全…）配报告正文模板，生成正式报告时替换 `{'{{占位符}}'}`；
        同一作用域取**最新一条**，没有则用内置版式。
      </Typography.Paragraph>
      <DataTable<ReportTemplate>
        tableKey="perf.reportTemplates"
        user={user}
        rowKey="id"
        rowSelection={canManage ? { selectedRowKeys: selectedIds, onChange: (keys) => setSelectedIds(keys as number[]) } : undefined}
        size="small"
        loading={loading}
        dataSource={rows}
        columns={columns}
        search={{ placeholder: '搜索模板名称 / 作用域', localFields: ['name', 'scope'] }}
        pagination={{ pageSize: 20, showSizeChanger: false, showTotal: (total) => `共 ${total} 条` }}
      />

      <Modal
        title={editing ? `编辑模板：${editing.name}` : '新建报告模板'}
        open={open}
        onCancel={() => setOpen(false)}
        confirmLoading={saving}
        okText="保存"
        okButtonProps={{ disabled: !canManage }}
        onOk={() => form.submit()}
        width={860}
        destroyOnHidden
      >
        <Form form={form} layout="vertical"
          onFinish={(values) => void submit(values as Record<string, unknown>)}>
          <Space size={12} style={{ display: 'flex' }}>
            <Form.Item name="name" label="模板名称" rules={[{ required: true, message: '请输入模板名称' }]}
              style={{ flex: 1 }}>
              <Input id="tpl-name" placeholder="如 性能测试正式报告" />
            </Form.Item>
            <Form.Item name="scope" label="作用域" initialValue="性能" style={{ width: 200 }}>
              <Input id="tpl-scope" placeholder="功能 / 性能 / 安全…" />
            </Form.Item>
          </Space>
          <Form.Item name="body" label="模板正文（Markdown，可用占位符）" getValueFromEvent={(value: string) => value}>
            <MarkdownEditor />
          </Form.Item>
        </Form>
      </Modal>
    </Card>
  )
}

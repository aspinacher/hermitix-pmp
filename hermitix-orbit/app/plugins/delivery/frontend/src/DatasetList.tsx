import { useCallback, useEffect, useRef, useState } from 'react'
import { Button, Card, Form, Input, Modal, Popconfirm, Select, Space, Tag, Typography, message } from 'antd'
import { DataTable, PageTitle, showError } from '@hermitix-orbit/plugin-ui'
import type { DataTableColumn, PluginPageProps } from '@hermitix-orbit/plugin-ui'

/**
 * 测试数据集管理页（16 册 §七 P1-1，S-220）：列表 / 新建 / 导入 / 下载 / 删除。
 *
 * <p>数据是**项目 × 工作类型**作用域的资产（`/api/v1/datasets` 经 scope() 自动补项目前缀）；
 * 导入走 `POST …/{id}/import`（`content` = CSV 的 Base64，**强制脱敏**——手机号 / 身份证 /
 * 卡号按列名遮蔽，16 册 §四纪律 1）；下载走 `GET …/{id}/content`（RawBytes）。</p>
 */
interface DatasetRow {
  id: number
  name: string
  description?: string
  rowCount: number
  version: number
  source: string
  sanitizeApplied?: number
  takeStrategy: string
  updateTime?: string
}

/** 取值策略显示名（值:显示名 逗号串；useOptions 可被 sys_config 覆盖）。 */
const DEFAULT_STRATEGIES = 'SEQUENTIAL:顺序,RANDOM:随机,UNIQUE:去重,BY_FIELD:按列匹配'

export default function DatasetList({ http, hasPermission, user }: PluginPageProps) {
  const [rows, setRows] = useState<DatasetRow[]>([])
  const [loading, setLoading] = useState(false)
  const [creating, setCreating] = useState(false)
  const [saving, setSaving] = useState(false)
  const [importTarget, setImportTarget] = useState<DatasetRow | null>(null)
  const [importing, setImporting] = useState(false)
  const [form] = Form.useForm()

  const canManage = hasPermission('dataset:manage')

  const load = useCallback(async () => {
    setLoading(true)
    try {
      const data = await http.get<DatasetRow[] | { list: DatasetRow[] }>('/api/v1/datasets')
      setRows(Array.isArray(data) ? data : (data?.list ?? []))
    } catch (cause) {
      showError(cause)
    } finally {
      setLoading(false)
    }
  }, [http])

  useEffect(() => {
    void load()
  }, [load])

  function openCreate() {
    form.resetFields()
    form.setFieldsValue({ takeStrategy: 'SEQUENTIAL' })
    setCreating(true)
  }

  async function submitCreate() {
    const values = await form.validateFields()
    setSaving(true)
    try {
      await http.post('/api/v1/datasets', values)
      message.success('已创建')
      setCreating(false)
      await load()
    } catch (cause) {
      showError(cause)
    } finally {
      setSaving(false)
    }
  }

  async function remove(row: DatasetRow) {
    try {
      await http.del(`/api/v1/datasets/${row.id}`)
      message.success('已删除')
      await load()
    } catch (cause) {
      showError(cause)
    }
  }

  /** 导入：选 CSV → Base64 → POST …/{id}/import（强制脱敏在服务端，前端只管送原文）。 */
  function pickImportFile(row: DatasetRow) {
    const input = document.createElement('input')
    input.type = 'file'
    input.accept = '.csv,text/csv'
    input.onchange = async () => {
      const file = input.files?.[0]
      if (!file) {
        return
      }
      const reader = new FileReader()
      reader.onload = async () => {
        const content = String(reader.result ?? '').split(',')[1] ?? ''
        setImporting(true)
        try {
          const result = await http.post<{ rowCount: number; sanitized: boolean }>(
              `/api/v1/datasets/${row.id}/import`, { content })
          message.success('已导入 ' + result.rowCount + ' 行' + (result.sanitized ? '（已脱敏）' : ''))
          await load()
        } catch (cause) {
          showError(cause)
        } finally {
          setImporting(false)
        }
      }
      reader.readAsDataURL(file)
    }
    input.click()
  }

  /** 下载：RawBytes → Blob 落地（消费方拿 CSV 喂参）。 */
  async function download(row: DatasetRow) {
    try {
      const blob = await http.downloadRaw(`/api/v1/datasets/${row.id}/content`)
      const url = URL.createObjectURL(blob)
      const a = document.createElement('a')
      a.href = url
      a.download = row.name + '.csv'
      a.click()
      URL.revokeObjectURL(url)
    } catch (cause) {
      showError(cause)
    }
  }

  const columns: DataTableColumn<DatasetRow>[] = [
    { title: '名称', dataIndex: 'name' },
    { title: '描述', dataIndex: 'description', ellipsis: true },
    { title: '行数', dataIndex: 'rowCount', width: 80, align: 'right' },
    { title: '版本', dataIndex: 'version', width: 70, align: 'right' },
    { title: '策略', dataIndex: 'takeStrategy', width: 110 },
    { title: '脱敏', dataIndex: 'sanitizeApplied', width: 70,
      render: (v: number) => (v ? <Tag color="green">已脱敏</Tag> : <Tag>未涉及</Tag>) },
    { title: '更新时间', dataIndex: 'updateTime', width: 160 },
    { title: '操作', key: 'ops', width: 200,
      render: (_: unknown, row: DatasetRow) => (
        <Space>
          {canManage && <Button size="small" onClick={() => pickImportFile(row)}>导入</Button>}
          <Button size="small" onClick={() => void download(row)}>下载</Button>
          {canManage && <Popconfirm title="删除该数据集？" onConfirm={() => void remove(row)}>
            <Button size="small" danger>删除</Button>
          </Popconfirm>}
        </Space>
      ) },
  ]

  return (
    <Card title={<PageTitle text="测试数据集" />}>
      <Space style={{ marginBottom: 12 }}>
        {canManage && <Button type="primary" onClick={openCreate}>新建数据集</Button>}
        <Typography.Text type="secondary">
          数据行在文件存储（行不进库）；导入的生产数据强制脱敏。
        </Typography.Text>
      </Space>
      <DataTable<DatasetRow> tableKey="dataset.list" user={user} rowKey="id" columns={columns} dataSource={rows} loading={loading} />
      <Modal title="新建数据集" open={creating} onOk={() => void submitCreate()}
        onCancel={() => setCreating(false)} confirmLoading={saving} destroyOnClose>
        <Form form={form} layout="vertical">
          <Form.Item name="name" label="名称" rules={[{ required: true, message: '名称必填' }]}>
            <Input placeholder="如：核心系统账户池" />
          </Form.Item>
          <Form.Item name="description" label="描述">
            <Input.TextArea rows={2} placeholder="这批数据给谁用、覆盖什么场景" />
          </Form.Item>
          <Form.Item name="takeStrategy" label="取值策略">
            <Select options={[
              { value: 'SEQUENTIAL', label: '顺序' },
              { value: 'RANDOM', label: '随机' },
              { value: 'UNIQUE', label: '去重' },
              { value: 'BY_FIELD', label: '按列匹配' },
            ]} />
          </Form.Item>
        </Form>
      </Modal>
      <Modal title={'导入 CSV：' + (importTarget?.name ?? '')} open={importing} footer={null}
        onCancel={() => setImportTarget(null)} destroyOnClose>
        <Typography.Text>选择 CSV 文件（首行为表头）；服务端强制脱敏后入库。</Typography.Text>
      </Modal>
    </Card>
  )
}

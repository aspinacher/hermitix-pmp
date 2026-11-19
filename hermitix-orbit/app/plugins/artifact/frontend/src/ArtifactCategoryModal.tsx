import { useCallback, useEffect, useState } from 'react'
import { Button, Form, Input, Modal, Popconfirm, Select, Space, Table, Tag, Typography, message } from 'antd'
import { DeleteOutlined, EditOutlined, PlusOutlined } from '@ant-design/icons'
import { showError } from '@hermitix-orbit/plugin-ui'
import type { PluginPageProps } from '@hermitix-orbit/plugin-ui'

/**
 * **制品分类的管理弹窗**（S-224）——分类的增删改与**类型约束**。
 *
 * <p><b>为什么分类要有元数据</b>：此前分类只是配置里的一串逗号——能加、不能管。
 * 用户要「分类需要支持自定义」⇒ 分类得能<b>增删改</b>、能带说明 / 排序 /
 * <b>扩展名白名单</b>（一类制品一套规则：压测引擎包是 zip/tar.gz，挡板包是 jar，
 * 此前<b>一律放行</b>）。</p>
 *
 * <p><b>内置分类不可删</b>（可改名称与约束）；<b>还有制品在用时也不可删</b>——
 * 那些制品会变成没归属的孤儿。</p>
 */

/** 分类的一行。 */
export interface ArtifactCategory {
  id: number
  code: string
  name: string
  description?: string
  icon?: string
  /** 允许的扩展名（逗号分隔；空 = 不限） */
  extensions?: string
  downloadable: number
  /** 1 = 内置分类（不可删） */
  builtin: number
  sortOrder: number
}

export default function ArtifactCategoryModal({
  open, onClose, http, canManage, categories, onChanged,
}: {
  /** 弹窗是否打开。 */
  open: boolean
  /** 关闭弹窗。 */
  onClose: () => void
  /** 平台接口（注入，便于单测与复用）。 */
  http: PluginPageProps['http']
  /** 有管理权限（可增删改）。 */
  canManage: boolean
  /** 分类清单。 */
  categories: ArtifactCategory[]
  /** 变更后回调（父组件负责刷新）。 */
  onChanged: () => void
}) {
  const [editing, setEditing] = useState<ArtifactCategory | null>(null)
  const [formOpen, setFormOpen] = useState(false)
  const [saving, setSaving] = useState(false)
  const [form] = Form.useForm()

  /** 新增：清空表单并打开表单弹窗。 */
  function create() {
    setEditing(null)
    form.resetFields()
    form.setFieldsValue({ downloadable: true, sortOrder: categories.length })
    setFormOpen(true)
  }

  /** 编辑：回填并打开表单弹窗（**code 不给改**——它是稳定键）。 */
  function edit(row: ArtifactCategory) {
    setEditing(row)
    form.setFieldsValue({
      code: row.code,
      name: row.name,
      description: row.description,
      icon: row.icon,
      extensions: row.extensions,
      downloadable: row.downloadable === 1,
      sortOrder: row.sortOrder,
    })
    setFormOpen(true)
  }

  /** 保存（新增与编辑同一个口，按 id 有无分）。 */
  async function save() {
    const values = await form.validateFields()
    setSaving(true)
    try {
      const payload = {
        id: editing?.id,
        code: editing ? editing.code : values.code,
        name: values.name,
        description: values.description,
        icon: values.icon,
        extensions: values.extensions,
        downloadable: values.downloadable !== false,
        sortOrder: values.sortOrder ?? 0,
      }
      await http.post('/api/v1/artifact-categories', payload)
      message.success(editing ? `分类「${values.name}」已更新` : `分类「${values.name}」已添加`)
      setFormOpen(false)
      onChanged()
    } catch (cause) {
      showError(cause)
    } finally {
      setSaving(false)
    }
  }

  /** 删除。 */
  async function remove(row: ArtifactCategory) {
    try {
      await http.del(`/api/v1/artifact-categories/${row.id}`)
      message.success(`分类「${row.name}」已删除`)
      onChanged()
    } catch (cause) {
      showError(cause)
    }
  }

  return (
    <>
      <Modal
        title="管理制品分类"
        open={open}
        onCancel={onClose}
        footer={[
          <Button key="close" onClick={onClose}>关闭</Button>,
          canManage && <Button key="new" type="primary" icon={<PlusOutlined />} onClick={create}>新增分类</Button>,
        ]}
        width={760}
      >
        <Typography.Paragraph type="secondary" style={{ fontSize: 12 }}>
          分类是制品的**第一层切分**。「扩展名白名单」是一类制品的**类型约束**：
          压测引擎包只收 zip / tar.gz，挡板包只收 jar，留空＝不限。
        </Typography.Paragraph>
        <Table<ArtifactCategory>
          rowKey="id" size="small" dataSource={categories} pagination={false}
          columns={[
            {
              title: '分类 id', dataIndex: 'code', width: 130,
              render: (value: string, row: ArtifactCategory) => (
                <Space size={4}>
                  <Typography.Text strong>{value}</Typography.Text>
                  {row.builtin === 1 && <Tag>内置</Tag>}
                </Space>
              ),
            },
            { title: '名称', dataIndex: 'name', width: 120 },
            {
              title: '扩展名白名单', dataIndex: 'extensions', width: 170,
              render: (value?: string) => value
                ? <Tag color="blue">{value}</Tag>
                : <Typography.Text type="secondary">不限</Typography.Text>,
            },
            {
              title: '说明', dataIndex: 'description', ellipsis: true,
              render: (value?: string) => value || '—',
            },
            {
              title: '操作', key: 'actions', width: 120,
              render: (_: unknown, row: ArtifactCategory) => (
                <Space size={4}>
                  {canManage && <Button type="link" icon={<EditOutlined />} onClick={() => edit(row)}>编辑</Button>}
                  {canManage && (
                    <Popconfirm title={`删除分类 ${row.name}？`} disabled={row.builtin === 1}
                      onConfirm={() => void remove(row)}>
                      <Button type="link" danger icon={<DeleteOutlined />} disabled={row.builtin === 1}>
                        删除
                      </Button>
                    </Popconfirm>
                  )}
                </Space>
              ),
            },
          ]}
        />
      </Modal>

      {/* 分类表单 */}
      <Modal
        title={editing ? `编辑分类 · ${editing.name}` : '新增分类'}
        open={formOpen}
        onCancel={() => setFormOpen(false)}
        onOk={() => void save()}
        confirmLoading={saving}
        okText="保存"
        cancelText="取消"
        destroyOnClose
      >
        <Form form={form} layout="vertical">
          <Form.Item name="code" label="分类 id"
            rules={[{ required: !editing, message: '请输入分类 id' }]}>
            {/* 编辑时不给改（稳定键：制品与其它域都按它引用） */}
            <Input id="category-code" disabled={!!editing}
              placeholder="大写字母 / 数字 / 下划线 / 连字符，如 ENGINE、DB-SCRIPT" />
          </Form.Item>
          <Form.Item name="name" label="名称" rules={[{ required: true, message: '请输入名称' }]}>
            <Input id="category-name" placeholder="如 压测引擎、挡板包" />
          </Form.Item>
          <Form.Item name="extensions" label="扩展名白名单"
            extra="逗号分隔；留空＝不限。**一类制品一套规则**——压测引擎包 zip/tar.gz、挡板包 jar">
            <Input id="category-extensions" placeholder="如 zip,tar.gz,tgz" />
          </Form.Item>
          <Space size={10} wrap>
            <Form.Item name="icon" label="图标名">
              <Input id="category-icon" style={{ width: 160 }} placeholder="如 AppstoreOutlined" />
            </Form.Item>
            <Form.Item name="sortOrder" label="排序">
              <Input id="category-sort-order" style={{ width: 90 }} />
            </Form.Item>
            <Form.Item name="downloadable" label="允许下载">
              <Select id="category-downloadable" style={{ width: 120 }}
                options={[{ value: true, label: '允许' }, { value: false, label: '不允许' }]} />
            </Form.Item>
          </Space>
          <Form.Item name="description" label="说明">
            <Input.TextArea id="category-description" rows={2} placeholder="这一类制品是什么" />
          </Form.Item>
        </Form>
      </Modal>
    </>
  )
}

import { useEffect, useState } from 'react'
import { Alert, Button, Card, Descriptions, Form, Input, Modal, Space, Tag, message } from 'antd'
import { ConvertToDefectDrawer, MarkdownEditor, MarkdownView, showError } from '@hermitix-orbit/plugin-ui'
import type { PluginPageProps } from '@hermitix-orbit/plugin-ui'
import type { TestCase } from './CaseList'

/**
 * 用例详情。
 *
 * <p>`GET/PUT /api/v1/cases/{id}`。编辑用**整体替换**语义：提交的是完整对象，
 * 因此打开表单时先把详情灌进去，避免「只改了名称、其它字段被清空」。</p>
 */
export default function CaseDetail({ http, params, navigate, hasPermission }: PluginPageProps) {
  const id = params.id
  const [detail, setDetail] = useState<TestCase | null>(null)
  const [error, setError] = useState<string | null>(null)
  const [loading, setLoading] = useState(true)
  const [editing, setEditing] = useState(false)
  const [converting, setConverting] = useState(false)
  const [saving, setSaving] = useState(false)
  const [form] = Form.useForm()

  const canEdit = hasPermission('case:edit')
  const canConvert = hasPermission('defect:manage')

  useEffect(() => {
    if (!id) {
      setError('缺少用例 ID')
      setLoading(false)
      return
    }
    setLoading(true)
    http
      .get<TestCase>(`/api/v1/cases/${id}`)
      .then(setDetail)
      .catch((cause: Error) => setError(cause.message))
      .finally(() => setLoading(false))
  }, [http, id])

  async function save(values: Partial<TestCase>) {
    if (!detail) {
      return
    }
    setSaving(true)
    try {
      // 整体替换：把详情里的字段铺开，再用表单值覆盖
      await http.put(`/api/v1/cases/${detail.id}`, { ...detail, ...values })
      message.success('已更新')
      setEditing(false)
      setDetail(await http.get<TestCase>(`/api/v1/cases/${detail.id}`))
    } catch (cause) {
      showError(cause)
    } finally {
      setSaving(false)
    }
  }

  if (error) {
    return (
      <Alert
        type="error"
        showIcon
        message="读取用例失败"
        description={error}
        action={
          <Button size="small" onClick={() => navigate('/cases')}>
            返回列表
          </Button>
        }
      />
    )
  }

  return (
    <Card
      title={detail ? `用例详情：${detail.name}` : '用例详情'}
      loading={loading}
      extra={
        <Space>
          <Button onClick={() => navigate('/cases')}>返回列表</Button>
          {canConvert && detail && (
            <Button onClick={() => setConverting(true)}>转缺陷</Button>
          )}
          {canEdit && detail && (
            <Button
              type="primary"
              onClick={() => {
                form.setFieldsValue({
                  name: detail.name,
                  module: detail.module,
                  description: detail.description,
                })
                setEditing(true)
              }}
            >
              编辑
            </Button>
          )}
        </Space>
      }
    >
      {detail && (
        <Descriptions
          column={1}
          items={[
            { key: 'name', label: '名称', children: detail.name },
            { key: 'module', label: '模块', children: detail.module || '—' },
            {
              key: 'tags',
              label: '标签',
              children:
                detail.tags && detail.tags.length > 0 ? (
                  <Space size={4} wrap>
                    {detail.tags.map((tag) => (
                      <Tag key={tag} color="blue">
                        {tag}
                      </Tag>
                    ))}
                  </Space>
                ) : (
                  '—'
                ),
            },
            { key: 'caseType', label: '用例类型', children: detail.caseType ?? '—' },
            { key: 'version', label: '版本', children: detail.version === undefined ? '—' : `v${detail.version}` },
            { key: 'creator', label: '创建人', children: detail.creator ?? '—' },
            { key: 'createTime', label: '创建时间', children: detail.createTime ?? '—' },
            { key: 'updateTime', label: '更新时间', children: detail.updateTime ?? '—' },
            {
              key: 'description',
              label: '描述',
              children: <MarkdownView value={detail.description} />,
            },
          ]}
        />
      )}

      <Modal
        title="编辑用例"
        open={editing}
        onCancel={() => setEditing(false)}
        confirmLoading={saving}
        onOk={() => form.submit()}
        destroyOnHidden
      >
        <Form form={form} layout="vertical" onFinish={save}>
          <Form.Item name="name" label="用例名称" rules={[{ required: true, message: '请输入用例名称' }]}>
            <Input id="name" />
          </Form.Item>
          <Form.Item name="module" label="所属模块">
            <Input id="module" />
          </Form.Item>
          <Form.Item name="description" label="描述" getValueFromEvent={(value: string) => value}>
            <MarkdownEditor />
          </Form.Item>
        </Form>
      </Modal>

      {detail && (
        <ConvertToDefectDrawer
          open={converting}
          sourceType="CASE"
          sourceId={detail.id}
          sourceTitle={detail.name}
          sourceDescription={detail.description}
          http={http}
          navigate={navigate}
          onClose={() => setConverting(false)}
        />
      )}
    </Card>
  )
}

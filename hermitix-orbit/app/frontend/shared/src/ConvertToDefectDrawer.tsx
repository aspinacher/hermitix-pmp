import { useEffect, useState } from 'react'
import { Alert, Button, Drawer, Form, Input, Select, Space, Tag, Typography, Upload, message } from 'antd'
import { UploadOutlined } from '@ant-design/icons'
import { showError } from './error'
import type { PluginPageProps } from './index'

export type DefectSourceType = 'CASE' | 'REQUIREMENT'

interface ConvertValues {
  title: string
  description?: string
  severity?: string
  priority?: string
  assignee?: string
  steps?: string
  expected?: string
  actual?: string
}

interface UploadedAttachment {
  token: string
  filename: string
  contentType: string
  size: number
}

export interface ConvertToDefectDrawerProps {
  open: boolean
  sourceType: DefectSourceType
  sourceId: number | string
  sourceTitle?: string
  sourceDescription?: string
  http: PluginPageProps['http']
  navigate: PluginPageProps['navigate']
  onClose: () => void
  onSuccess?: (defectId: number | string) => void
}

/** 用例 / 需求共用的转缺陷抽屉；附件先走内核上传，再提交真实 file token。 */
export default function ConvertToDefectDrawer({
  open, sourceType, sourceId, sourceTitle, sourceDescription, http, navigate, onClose, onSuccess,
}: ConvertToDefectDrawerProps) {
  const [form] = Form.useForm<ConvertValues>()
  const [attachments, setAttachments] = useState<UploadedAttachment[]>([])
  const [uploading, setUploading] = useState(false)
  const [submitting, setSubmitting] = useState(false)
  const [createdId, setCreatedId] = useState<number | string | null>(null)

  useEffect(() => {
    if (!open) return
    form.resetFields()
    form.setFieldsValue({
      title: sourceTitle ?? '',
      description: sourceDescription,
      severity: '一般',
      priority: 'MEDIUM',
    })
    setAttachments([])
    setCreatedId(null)
  }, [open, sourceId, sourceType, sourceTitle, sourceDescription, form])

  async function uploadAttachment(file: File) {
    setUploading(true)
    try {
      const uploaded = await http.upload<UploadedAttachment>('/api/v1/me/uploads', file)
      setAttachments((current) => [...current, uploaded])
      message.success(`附件「${uploaded.filename}」已上传`)
    } catch (cause) {
      showError(cause)
    } finally {
      setUploading(false)
    }
  }

  async function submit(values: ConvertValues) {
    setSubmitting(true)
    try {
      const path = sourceType === 'CASE'
        ? `/api/v1/cases/${sourceId}/defects`
        : `/api/v1/requirements/${sourceId}/defects`
      const created = await http.post<{ id: number | string }>(path, {
        ...values,
        attachments: attachments.map((attachment) => attachment.token),
      })
      setCreatedId(created.id)
      message.success(`缺陷 #${created.id} 已创建`)
      onSuccess?.(created.id)
    } catch (cause) {
      showError(cause)
    } finally {
      setSubmitting(false)
    }
  }

  return (
    <Drawer
      title={`从${sourceType === 'CASE' ? '用例' : '需求'}转缺陷`}
      open={open}
      onClose={onClose}
      width={640}
      destroyOnHidden
      footer={
        <Space style={{ display: 'flex', justifyContent: 'flex-end' }}>
          <Button onClick={onClose}>关闭</Button>
          <Button type="primary" loading={submitting} disabled={uploading || createdId !== null} onClick={() => form.submit()}>
            创建缺陷
          </Button>
        </Space>
      }
    >
      <Space orientation="vertical" size={16} style={{ display: 'flex' }}>
        {createdId !== null && (
          <Alert
            type="success"
            showIcon
            message={`缺陷 #${createdId} 已创建`}
            action={<Button size="small" onClick={() => navigate(`/defects/${createdId}`)}>查看缺陷</Button>}
          />
        )}
        <Typography.Text type="secondary">
          来源：{sourceType === 'CASE' ? '测试用例' : '需求'} #{sourceId}
        </Typography.Text>
        <Form form={form} layout="vertical" onFinish={submit} disabled={createdId !== null}>
          <Form.Item name="title" label="缺陷标题" rules={[{ required: true, message: '请输入缺陷标题' }]}>
            <Input placeholder="如：登录接口返回 500" />
          </Form.Item>
          <Form.Item name="description" label="详细描述">
            <Input.TextArea rows={4} placeholder="缺陷背景与影响" />
          </Form.Item>
          <Space.Compact block>
            <Form.Item name="severity" label="严重程度" style={{ width: '50%', marginRight: 12 }}>
              <Select options={['致命', '严重', '一般', '微小', '建议'].map((value) => ({ value, label: value }))} />
            </Form.Item>
            <Form.Item name="priority" label="紧急程度" style={{ width: '50%' }}>
              <Select options={[{ value: 'HIGH', label: '高' }, { value: 'MEDIUM', label: '中' }, { value: 'LOW', label: '低' }]} />
            </Form.Item>
          </Space.Compact>
          <Form.Item name="assignee" label="处理人">
            <Input placeholder="处理人用户名或姓名（可选）" />
          </Form.Item>
          <Form.Item name="steps" label="复现步骤">
            <Input.TextArea rows={4} placeholder="按顺序描述复现操作" />
          </Form.Item>
          <Form.Item name="expected" label="期望结果">
            <Input.TextArea rows={3} />
          </Form.Item>
          <Form.Item name="actual" label="实际结果">
            <Input.TextArea rows={3} />
          </Form.Item>
          <Form.Item label="现场附件（可选）" extra="文件先上传至平台，创建缺陷时提交已上传文件的 token；未上传成功不会创建附件关联。">
            <Upload
              showUploadList={false}
              multiple
              disabled={uploading || createdId !== null}
              beforeUpload={(file) => { void uploadAttachment(file as File); return false }}
            >
              <Button icon={<UploadOutlined />} loading={uploading}>上传附件</Button>
            </Upload>
            {attachments.length > 0 && (
              <Space size={4} wrap style={{ marginTop: 8, display: 'flex' }}>
                {attachments.map((attachment) => (
                  <Tag
                    key={attachment.token}
                    closable={createdId === null}
                    onClose={(event) => {
                      event.preventDefault()
                      setAttachments((current) => current.filter((item) => item.token !== attachment.token))
                    }}
                  >
                    {attachment.filename}
                  </Tag>
                ))}
              </Space>
            )}
          </Form.Item>
        </Form>
      </Space>
    </Drawer>
  )
}

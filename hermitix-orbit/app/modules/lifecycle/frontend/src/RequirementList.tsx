import { useCallback, useEffect, useState } from 'react'
import { Button, Card, Drawer, Form, Input, InputNumber, Modal, Popconfirm, Select, Space, Table, Tag, Timeline, Typography, message } from 'antd'
import type { PluginPageProps } from '@hermitix-orbit/plugin-ui'
import { ConvertToDefectDrawer, DataTable, PageTitle, showError } from '@hermitix-orbit/plugin-ui'
import type { DataTableColumn } from '@hermitix-orbit/plugin-ui'

/**
 * 需求列表（LC-03，路由 requirement.list）。
 *
 * <p>接口一律走「裸路径 + 运行时自动补项目前缀」（S-230）：GET/POST /api/v1/requirements、
 * GET /api/v1/requirements/{id}（带 reviews/links 子数组）、POST .../reviews、POST .../links、
 * DELETE .../links/{linkId}。行点击开抽屉看描述与评审时间线，并就地登记评审 / 挂接追溯。</p>
 */

/** 列表行（requirement.list 带三个子查询计数列） */
interface RequirementRow {
  id: number
  code: string
  title: string
  priority: string
  status: string
  caseCount: number
  defectCount: number
  reviewCount: number
  creator?: string
  createTime?: string
}

/** 需求评审时间线节点 */
interface ReqReview {
  id: number
  conclusion: string
  participants?: string
  reviewDate?: string
  note?: string
}

/** 需求追溯挂接（需求 ↔ 用例/缺陷/里程碑） */
interface ReqLink {
  id: number
  targetType: string
  targetId: number
}

/** 详情 = 列表行 + 描述 + reviews/links 两个子数组 */
interface RequirementDetail extends RequirementRow {
  description?: string
  reviews?: ReqReview[]
  links?: ReqLink[]
}

interface CreateValues {
  title: string
  priority: string
  description?: string
}

interface ReviewValues {
  conclusion: string
  participants?: string
  note?: string
}

interface LinkValues {
  targetType: string
  targetId: number
}

/** 优先级 → Tag 预设色（P3 缺省灰）；状态色同理——写死色值会破暗色模式（ratchet 口径） */
const PRIORITY_COLOR: Record<string, string | undefined> = { P0: 'red', P1: 'orange', P2: 'blue', P3: undefined }
const STATUS_COLOR: Record<string, string | undefined> = { DRAFT: undefined, REVIEWED: 'blue', IMPLEMENTED: 'green', VERIFIED: 'green' }
const PRIORITY_OPTIONS = [
  { value: 'P0', label: 'P0（最高）' },
  { value: 'P1', label: 'P1' },
  { value: 'P2', label: 'P2' },
  { value: 'P3', label: 'P3' },
]
/** 需求评审结论（后端枚举 PASS|PASS_WITH_NOTES|REJECT|DEFER） */
const REVIEW_OPTIONS = [
  { value: 'PASS', label: '通过' },
  { value: 'PASS_WITH_NOTES', label: '有保留通过' },
  { value: 'REJECT', label: '驳回' },
  { value: 'DEFER', label: '暂缓' },
]
/** 评审结论 → 时间线节点色（antd Timeline 只认 blue/red/green/gray）与文案 */
const CONCLUSION_META: Record<string, { color?: string; label: string }> = {
  PASS: { color: 'green', label: '通过' },
  PASS_WITH_NOTES: { color: 'blue', label: '有保留通过' },
  REJECT: { color: 'red', label: '驳回' },
  DEFER: { color: 'gray', label: '暂缓' },
}
const LINK_TYPE_OPTIONS = [
  { value: 'CASE', label: '用例' },
  { value: 'DEFECT', label: '缺陷' },
  { value: 'MILESTONE', label: '里程碑' },
]
const LINK_TYPE_LABEL: Record<string, string> = { CASE: '用例', DEFECT: '缺陷', MILESTONE: '里程碑' }

export default function RequirementList({ http, user, hasPermission, navigate }: PluginPageProps) {
  const [rows, setRows] = useState<RequirementRow[]>([])
  const [loading, setLoading] = useState(false)
  const [creating, setCreating] = useState(false)
  const [detail, setDetail] = useState<RequirementDetail | null>(null)
  const [converting, setConverting] = useState(false)
  const [savingReview, setSavingReview] = useState(false)
  const [savingLink, setSavingLink] = useState(false)
  const [createForm] = Form.useForm<CreateValues>()
  const [reviewForm] = Form.useForm<ReviewValues>()
  const [linkForm] = Form.useForm<LinkValues>()

  const load = useCallback(async () => {
    setLoading(true)
    try {
      setRows((await http.get<RequirementRow[]>('/api/v1/requirements')) ?? [])
    } catch (cause) {
      showError(cause)
    } finally {
      setLoading(false)
    }
  }, [http])

  useEffect(() => { void load() }, [load])

  async function openDetail(row: RequirementRow) {
    try {
      setDetail(await http.get<RequirementDetail>(`/api/v1/requirements/${row.id}`))
    } catch (cause) {
      showError(cause)
    }
  }

  async function reloadDetail(id: number) {
    try {
      setDetail(await http.get<RequirementDetail>(`/api/v1/requirements/${id}`))
    } catch (cause) {
      showError(cause)
    }
  }

  async function create(values: CreateValues) {
    try {
      await http.post('/api/v1/requirements', { ...values, title: values.title.trim() })
      message.success('需求已登记（编号自动生成，初始 DRAFT）')
      setCreating(false)
      createForm.resetFields()
      await load()
    } catch (cause) {
      showError(cause)
    }
  }

  async function addReview(values: ReviewValues) {
    if (!detail) return
    setSavingReview(true)
    try {
      await http.post(`/api/v1/requirements/${detail.id}/reviews`, values)
      message.success('评审已登记（首条评审会把 DRAFT 推到 REVIEWED）')
      reviewForm.resetFields()
      await reloadDetail(detail.id)
      await load()
    } catch (cause) {
      showError(cause)
    } finally {
      setSavingReview(false)
    }
  }

  async function addLink(values: LinkValues) {
    if (!detail) return
    if (values.targetId === null || values.targetId === undefined) {
      message.warning('请填写目标 ID（数字）')
      return
    }
    setSavingLink(true)
    try {
      await http.post(`/api/v1/requirements/${detail.id}/links`, values)
      message.success(`已挂接${LINK_TYPE_LABEL[values.targetType] ?? values.targetType} #${values.targetId}`)
      linkForm.resetFields()
      await reloadDetail(detail.id)
      await load()
    } catch (cause) {
      showError(cause)
    } finally {
      setSavingLink(false)
    }
  }

  async function removeLink(link: ReqLink) {
    if (!detail) return
    try {
      await http.del(`/api/v1/requirements/${detail.id}/links/${link.id}`)
      message.success('挂接已解除')
      await reloadDetail(detail.id)
      await load()
    } catch (cause) {
      showError(cause)
    }
  }

  const columns: DataTableColumn<RequirementRow>[] = [
    { title: 'REQ 编号', dataIndex: 'code', sortable: true, width: 110 },
    { title: '标题', dataIndex: 'title', minWidth: 200 },
    {
      title: '优先级', dataIndex: 'priority', sortable: true, width: 90,
      render: (value: string) => <Tag color={PRIORITY_COLOR[value]}>{value}</Tag>,
    },
    {
      title: '状态', dataIndex: 'status', sortable: true, width: 120,
      render: (value: string) => <Tag color={STATUS_COLOR[value]}>{value}</Tag>,
    },
    {
      title: '追溯计数', key: 'trace', width: 140, sortable: (a, b) => (a.caseCount + a.defectCount) - (b.caseCount + b.defectCount),
      render: (_, row) => <span>用例 {row.caseCount} · 缺陷 {row.defectCount}</span>,
    },
    { title: '评审数', dataIndex: 'reviewCount', sortable: true, width: 80, align: 'right' },
    {
      title: '操作', key: 'ops', width: 80, resizable: false, alwaysShow: true, fixed: 'right',
      render: (_, row) => <Button type="link" size="small" onClick={() => void openDetail(row)}>详情</Button>,
    },
  ]

  return (
    <Card
      title={<PageTitle text="需求列表" topic="requirement.list" />}
      extra={
        <Button type="primary" onClick={() => setCreating(true)}>新建需求</Button>
      }
    >
      <DataTable<RequirementRow>
        tableKey="lifecycle.requirements"
        user={user}
        rowKey="id"
        columns={columns}
        dataSource={rows}
        loading={loading}
        onRow={(record) => ({ onClick: () => void openDetail(record), style: { cursor: 'pointer' } })}
        pagination={{ showSizeChanger: true, showTotal: (count) => `共 ${count} 条` }}
      />

      <Modal
        title="新建需求"
        open={creating}
        onCancel={() => setCreating(false)}
        onOk={() => createForm.submit()}
        destroyOnHidden
      >
        <Form form={createForm} layout="vertical" onFinish={create}>
          <Form.Item name="title" label="标题" rules={[{ required: true, message: '请输入需求标题' }]}>
            <Input placeholder="如：订单导出支持 Excel" />
          </Form.Item>
          <Form.Item name="priority" label="优先级" initialValue="P2">
            <Select options={PRIORITY_OPTIONS} />
          </Form.Item>
          <Form.Item name="description" label="描述">
            <Input.TextArea rows={4} placeholder="需求背景与验收要点" />
          </Form.Item>
        </Form>
      </Modal>

      <Drawer
        title={detail ? `${detail.code} ${detail.title}` : '需求详情'}
        open={detail !== null}
        onClose={() => setDetail(null)}
        width={620}
      >
        {detail && (
          <Space orientation="vertical" size={20} style={{ width: '100%' }}>
            <div>
              <Space size={8} wrap>
                <Tag color={PRIORITY_COLOR[detail.priority]}>{detail.priority}</Tag>
                <Tag color={STATUS_COLOR[detail.status]}>{detail.status}</Tag>
                <Typography.Text type="secondary">创建人 {detail.creator ?? '—'}</Typography.Text>
                {hasPermission('defect:manage') && (
                  <Button size="small" onClick={() => setConverting(true)}>转缺陷</Button>
                )}
              </Space>
              <Typography.Paragraph style={{ marginTop: 8, whiteSpace: 'pre-wrap' }}>
                {detail.description || '（无描述）'}
              </Typography.Paragraph>
            </div>

            <div>
              <Typography.Title level={5}>评审时间线</Typography.Title>
              {(detail.reviews ?? []).length > 0 ? (
                <Timeline
                  items={(detail.reviews ?? []).map((review) => {
                    const meta = CONCLUSION_META[review.conclusion] ?? { label: review.conclusion }
                    return {
                      color: meta.color,
                      content: (
                        <div>
                          <Space size={6}>
                            <Tag color={meta.color}>{meta.label}</Tag>
                            <Typography.Text type="secondary">{review.reviewDate ?? '—'}</Typography.Text>
                          </Space>
                          {review.participants && <div>参与人：{review.participants}</div>}
                          {review.note && <Typography.Text type="secondary">{review.note}</Typography.Text>}
                        </div>
                      ),
                    }
                  })}
                />
              ) : (
                <Typography.Text type="secondary">暂无评审记录——首次评审会把需求从 DRAFT 推到 REVIEWED。</Typography.Text>
              )}
              <Form form={reviewForm} layout="vertical" onFinish={addReview} style={{ marginTop: 8 }}>
                <Form.Item name="conclusion" label="登记评审结论" rules={[{ required: true, message: '请选择评审结论' }]}>
                  <Select options={REVIEW_OPTIONS} placeholder="PASS / PASS_WITH_NOTES / REJECT / DEFER" />
                </Form.Item>
                <Form.Item name="participants" label="参与人">
                  <Input placeholder="逗号分隔，如：张三,李四" />
                </Form.Item>
                <Form.Item name="note" label="意见备注">
                  <Input.TextArea rows={2} placeholder="评审要点（可选）" />
                </Form.Item>
                <Button type="primary" htmlType="submit" loading={savingReview}>登记评审</Button>
              </Form>
            </div>

            <div>
              <Typography.Title level={5}>追溯挂接（用例 / 缺陷 / 里程碑）</Typography.Title>
              <Table<ReqLink>
                rowKey="id"
                size="small"
                pagination={false}
                dataSource={detail.links ?? []}
                locale={{ emptyText: '尚未挂接任何用例 / 缺陷 / 里程碑' }}
                columns={[
                  { title: '类型', dataIndex: 'targetType', width: 110, render: (value: string) => LINK_TYPE_LABEL[value] ?? value },
                  { title: '目标 ID', dataIndex: 'targetId', width: 110 },
                  {
                    title: '操作', key: 'ops', width: 90,
                    render: (_, link) => (
                      <Popconfirm title="解除该挂接？" onConfirm={() => void removeLink(link)}>
                        <Button type="link" danger size="small">解除</Button>
                      </Popconfirm>
                    ),
                  },
                ]}
              />
              <Form form={linkForm} layout="inline" onFinish={addLink} style={{ marginTop: 12 }}>
                <Form.Item name="targetType" initialValue="CASE" rules={[{ required: true, message: '请选择类型' }]}>
                  <Select options={LINK_TYPE_OPTIONS} style={{ width: 110 }} />
                </Form.Item>
                <Form.Item name="targetId" rules={[{ required: true, message: '请填写目标 ID' }]}>
                  <InputNumber placeholder="目标 ID" min={1} style={{ width: 120 }} />
                </Form.Item>
                <Form.Item>
                  <Button type="primary" htmlType="submit" loading={savingLink}>挂接</Button>
                </Form.Item>
              </Form>
            </div>
          </Space>
        )}
      </Drawer>

      {detail && (
        <ConvertToDefectDrawer
          open={converting}
          sourceType="REQUIREMENT"
          sourceId={detail.id}
          sourceTitle={detail.title}
          sourceDescription={detail.description}
          http={http}
          navigate={navigate}
          onClose={() => setConverting(false)}
          onSuccess={() => {
            void reloadDetail(detail.id)
            void load()
          }}
        />
      )}
    </Card>
  )
}

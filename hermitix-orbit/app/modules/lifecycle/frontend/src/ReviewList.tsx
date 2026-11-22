import { useCallback, useEffect, useMemo, useState } from 'react'
import { Button, Card, DatePicker, Divider, Form, Input, Modal, Select, Space, Table, Tag, Typography, message } from 'antd'
import { type Dayjs } from 'dayjs'
import type { PluginPageProps } from '@hermitix-orbit/plugin-ui'
import { PageTitle, showError } from '@hermitix-orbit/plugin-ui'

/**
 * 设计评审与基线（LC-04，路由 review.list）。
 *
 * <p>上半：GET /api/v1/reviews 按 targetRef 分组展示；「登记评审」Modal 支持意见动态行——
 * conclusion = REJECT 时至少一条意见（前端拦截 + 后端 1001 双保险）。意见随评审单一起落库。</p>
 *
 * <p>下半：基线区——POST /api/v1/baselines 设基线；GET /api/v1/baselines?targetType=&targetRef=
 * 查询展示（同一对象多基线并存，最新在前）。</p>
 */

/** 评审记录行（lcReview.list，带意见计数子查询） */
interface ReviewRow {
  id: number
  targetType: string
  targetRef: string
  conclusion: string
  participants?: string
  reviewDate?: string
  createTime?: string
  opinionCount: number
}

/** 基线行（baseline.list，set_at 倒序） */
interface BaselineRow {
  id: number
  targetType: string
  targetRef: string
  baselineTag: string
  snapshotRef?: string
  setBy?: string
  setAt?: string
}

interface ReviewFormValues {
  targetType: string
  targetRef: string
  conclusion: string
  participants?: string
  reviewDate?: Dayjs
  opinions?: { text?: string }[]
}

interface BaselineFormValues {
  targetType: string
  targetRef: string
  baselineTag: string
  snapshotRef?: string
}

const TARGET_OPTIONS = [
  { value: 'DOC', label: 'DOC（文档）' },
  { value: 'DESIGN', label: 'DESIGN（设计）' },
]
const CONCLUSION_OPTIONS = [
  { value: 'PASS', label: '通过' },
  { value: 'CONDITIONAL', label: '有条件通过' },
  { value: 'REJECT', label: '驳回' },
]
/** 评审结论 → Tag 预设色 + 文案（PASS 绿 / CONDITIONAL 橙 / REJECT 红） */
const CONCLUSION_TAG: Record<string, { color?: string; label: string }> = {
  PASS: { color: 'green', label: '通过' },
  CONDITIONAL: { color: 'orange', label: '有条件通过' },
  REJECT: { color: 'red', label: '驳回' },
}

export default function ReviewList({ http }: PluginPageProps) {
  const [rows, setRows] = useState<ReviewRow[]>([])
  const [loading, setLoading] = useState(false)
  const [registering, setRegistering] = useState(false)
  const [savingBaseline, setSavingBaseline] = useState(false)
  const [queryingBaselines, setQueryingBaselines] = useState(false)
  const [baselines, setBaselines] = useState<BaselineRow[]>([])
  const [baselineMeta, setBaselineMeta] = useState('（尚未查询）')
  const [reviewOpen, setReviewOpen] = useState(false)
  const [reviewForm] = Form.useForm<ReviewFormValues>()
  const [baselineForm] = Form.useForm<BaselineFormValues>()

  const load = useCallback(async () => {
    setLoading(true)
    try {
      setRows((await http.get<ReviewRow[]>('/api/v1/reviews')) ?? [])
    } catch (cause) {
      showError(cause)
    } finally {
      setLoading(false)
    }
  }, [http])

  useEffect(() => { void load() }, [load])

  /** 按评审对象分组（DOC·xxx / DESIGN·yyy），组内按登记时间倒序展示 */
  const groups = useMemo(() => {
    const map = new Map<string, ReviewRow[]>()
    for (const row of rows) {
      const key = `${row.targetType}·${row.targetRef}`
      const list = map.get(key) ?? []
      list.push(row)
      map.set(key, list)
    }
    return [...map.entries()].map(([key, items]) => ({ key, items }))
  }, [rows])

  async function registerReview(values: ReviewFormValues) {
    const opinions = (values.opinions ?? [])
      .map((item) => (item.text ?? '').trim())
      .filter((text) => text.length > 0)
    if (values.conclusion === 'REJECT' && opinions.length === 0) {
      message.warning('驳回（REJECT）必须附至少一条意见——没意见的驳回等于不许过又不说为什么')
      return
    }
    setRegistering(true)
    try {
      await http.post('/api/v1/reviews', {
        targetType: values.targetType,
        targetRef: values.targetRef.trim(),
        conclusion: values.conclusion,
        participants: values.participants,
        reviewDate: values.reviewDate ? values.reviewDate.format('YYYY-MM-DD') : undefined,
        opinions,
      })
      message.success('评审已登记')
      setReviewOpen(false)
      reviewForm.resetFields()
      await load()
    } catch (cause) {
      showError(cause)
    } finally {
      setRegistering(false)
    }
  }

  async function queryBaselines() {
    const { targetType, targetRef } = baselineForm.getFieldsValue(['targetType', 'targetRef'])
    const ref = (targetRef ?? '').trim()
    if (!ref) {
      message.warning('查询基线需要先填「对象类型 + 对象引用」')
      return
    }
    setQueryingBaselines(true)
    try {
      const list = (await http.get<BaselineRow[]>('/api/v1/baselines', { targetType, targetRef: ref })) ?? []
      setBaselines(list)
      setBaselineMeta(`${targetType} · ${ref}（共 ${list.length} 条，最新在前）`)
    } catch (cause) {
      showError(cause)
    } finally {
      setQueryingBaselines(false)
    }
  }

  async function saveBaseline(values: BaselineFormValues) {
    setSavingBaseline(true)
    try {
      // 后端幂等：同一（对象，tag）重复设基线返回现有清单；响应即该对象基线列表（最新在前）
      const list = (await http.post<BaselineRow[]>('/api/v1/baselines', {
        targetType: values.targetType,
        targetRef: values.targetRef.trim(),
        baselineTag: values.baselineTag.trim(),
        snapshotRef: values.snapshotRef,
      })) ?? []
      setBaselines(list)
      setBaselineMeta(`${values.targetType} · ${values.targetRef.trim()}（共 ${list.length} 条，最新在前）`)
      message.success('基线已登记（同一对象多基线并存，以最新为准；基线后改动请走变更提单）')
      await load()
    } catch (cause) {
      showError(cause)
    } finally {
      setSavingBaseline(false)
    }
  }

  return (
    <Card
      title={<PageTitle text="设计评审与基线" topic="review.list" />}
      extra={<Button type="primary" onClick={() => setReviewOpen(true)}>登记评审</Button>}
    >
      {groups.length === 0 && !loading && (
        <Typography.Text type="secondary">暂无评审记录——点右上角「登记评审」开始。</Typography.Text>
      )}
      {groups.map((group) => (
        <div key={group.key} style={{ marginBottom: 24 }}>
          <Typography.Title level={5} style={{ marginBottom: 8 }}>
            {group.key}
            <Typography.Text type="secondary" style={{ marginLeft: 8, fontSize: 12, fontWeight: 'normal' }}>
              {group.items.length} 次评审
            </Typography.Text>
          </Typography.Title>
          <Table<ReviewRow>
            rowKey="id"
            size="small"
            loading={loading}
            pagination={false}
            dataSource={group.items}
            columns={[
              { title: '日期', dataIndex: 'reviewDate', width: 120, render: (value?: string) => value ?? '—' },
              {
                title: '结论', dataIndex: 'conclusion', width: 130,
                render: (value: string) => {
                  const tag = CONCLUSION_TAG[value] ?? { label: value }
                  return <Tag color={tag.color}>{tag.label}</Tag>
                },
              },
              { title: '参与人', dataIndex: 'participants', render: (value?: string) => value ?? '—' },
              { title: '意见数', dataIndex: 'opinionCount', width: 90, align: 'right' },
            ]}
          />
        </div>
      ))}

      <Divider />
      <Typography.Title level={4}>设计基线</Typography.Title>
      <Typography.Paragraph type="secondary" style={{ fontSize: 12 }}>
        把某评审对象在某次快照上冻结为基线：同一对象可多基线并存（历史保留），以最新为准；基线后的改动应走变更流程。
      </Typography.Paragraph>
      <Form form={baselineForm} layout="vertical" onFinish={saveBaseline}>
        <div style={{ display: 'flex', gap: 8, flexWrap: 'wrap', alignItems: 'flex-start' }}>
          <Form.Item name="targetType" label="对象类型" initialValue="DOC" rules={[{ required: true, message: '请选择对象类型' }]}>
            <Select options={TARGET_OPTIONS} style={{ width: 150 }} />
          </Form.Item>
          <Form.Item name="targetRef" label="对象引用（targetRef）" rules={[{ required: true, message: '请输入对象引用' }]}>
            <Input placeholder="如：需求规格书 v1.2" style={{ width: 220 }} />
          </Form.Item>
          <Form.Item name="baselineTag" label="基线标识" rules={[{ required: true, message: '请输入基线标识' }]}>
            <Input placeholder="如：B1 / v1.0" style={{ width: 160 }} />
          </Form.Item>
          <Form.Item name="snapshotRef" label="快照引用">
            <Input placeholder="可选，如 git tag" style={{ width: 180 }} />
          </Form.Item>
          <Form.Item label=" ">
            <Space>
              <Button type="primary" htmlType="submit" loading={savingBaseline}>设为基线</Button>
              <Button onClick={() => void queryBaselines()} loading={queryingBaselines}>查询基线</Button>
            </Space>
          </Form.Item>
        </div>
      </Form>
      <Typography.Text type="secondary">当前基线对象：{baselineMeta}</Typography.Text>
      <Table<BaselineRow>
        rowKey="id"
        size="small"
        style={{ marginTop: 8 }}
        pagination={false}
        dataSource={baselines}
        locale={{ emptyText: '无基线记录——先在上方填写对象并「设为基线」或「查询基线」' }}
        columns={[
          { title: '基线标识', dataIndex: 'baselineTag', width: 140 },
          { title: '快照引用', dataIndex: 'snapshotRef', render: (value?: string) => value ?? '—' },
          { title: '设置人', dataIndex: 'setBy', width: 120, render: (value?: string) => value ?? '—' },
          { title: '设置时间', dataIndex: 'setAt', width: 180, render: (value?: string) => value ?? '—' },
        ]}
      />

      <Modal
        title="登记评审"
        open={reviewOpen}
        onCancel={() => setReviewOpen(false)}
        onOk={() => reviewForm.submit()}
        confirmLoading={registering}
        width={640}
        destroyOnHidden
      >
        <Form form={reviewForm} layout="vertical" onFinish={registerReview}>
          <Form.Item name="targetType" label="评审对象类型" initialValue="DOC" rules={[{ required: true, message: '请选择对象类型' }]}>
            <Select options={TARGET_OPTIONS} />
          </Form.Item>
          <Form.Item name="targetRef" label="评审对象引用（targetRef）" rules={[{ required: true, message: '请输入评审对象引用' }]}>
            <Input placeholder="如：需求规格书 v1.2" />
          </Form.Item>
          <Form.Item name="conclusion" label="结论" rules={[{ required: true, message: '请选择评审结论' }]}>
            <Select options={CONCLUSION_OPTIONS} placeholder="PASS / CONDITIONAL / REJECT" />
          </Form.Item>
          <Form.Item name="participants" label="参与人">
            <Input placeholder="逗号分隔，如：张三,李四" />
          </Form.Item>
          <Form.Item name="reviewDate" label="评审日期">
            <DatePicker style={{ width: '100%' }} placeholder="缺省取今天" />
          </Form.Item>
          <Form.Item label="意见清单（驳回时至少一条）" required={false}>
            <Form.List name="opinions">
              {(fields, { add, remove }) => (
                <Space orientation="vertical" style={{ width: '100%' }}>
                  {fields.map((field) => (
                    <Space key={field.key} style={{ display: 'flex' }} align="baseline">
                      <Form.Item name={[field.name, 'text']} noStyle>
                        <Input placeholder="意见内容" style={{ width: 420 }} />
                      </Form.Item>
                      <Button type="text" danger onClick={() => remove(field.name)}>删除</Button>
                    </Space>
                  ))}
                  <Button type="dashed" onClick={() => add()} style={{ width: 160 }}>加一条意见</Button>
                </Space>
              )}
            </Form.List>
          </Form.Item>
        </Form>
      </Modal>
    </Card>
  )
}

import { useCallback, useEffect, useState } from 'react'
import {
  Button, Card, Form, Input, Modal, Select, Space, Table, Tabs, Tag, Typography, message,
} from 'antd'
import { PlusOutlined } from '@ant-design/icons'
import { PageTitle, showError } from '@hermitix-orbit/plugin-ui'
import type { PluginPageProps } from '@hermitix-orbit/plugin-ui'

/** 风险行（risk.list）：等级 HIGH|MID|LOW，状态 OPEN|TRACKING|CLOSED。 */
interface Risk {
  id: number
  description: string
  level: string
  status: string
  mitigation?: string
  closeNote?: string
  creator?: string
  createTime?: string
}

/** 变更行（change.list）：编号后端自动生成；结论 PENDING 才能评审。 */
interface ChangeRow {
  id: number
  code: string
  content: string
  impactText?: string
  conclusion: string
  reviewer?: string
  createTime?: string
}

// Tag 预设语义色（antd 枚举，不写死色值）
const LEVEL_META: Record<string, string> = { HIGH: 'red', MID: 'orange', LOW: 'green' }
const LEVEL_LABEL: Record<string, string> = { HIGH: '高', MID: '中', LOW: '低' }
const RISK_STATUS_META: Record<string, string> = { OPEN: 'red', TRACKING: 'blue', CLOSED: 'green' }
const RISK_STATUS_LABEL: Record<string, string> = { OPEN: '待处理', TRACKING: '跟踪中', CLOSED: '已关闭' }
const CONCLUSION_META: Record<string, string> = { PENDING: 'default', APPROVED: 'green', REJECTED: 'red' }
const CONCLUSION_LABEL: Record<string, string> = { PENDING: '待评审', APPROVED: '通过', REJECTED: '驳回' }

/**
 * 风险与变更（riskchange.board，LC-06）：风险登记与三态流转 + 变更评审，上下两个区块。
 *
 * <p>风险闭环双保险：CLOSED 必须带 closeNote——前端 Modal 强制输入后端 1001 兜底；
 * 变更只许评审一次：非 PENDING 的行按钮禁用，后端同样拒（拒绝不可复活）。</p>
 */
export default function RiskChangeBoard({ http }: PluginPageProps) {
  return (
    <Card title={<PageTitle text="风险与变更" topic="riskchange.board" />}>
      <Tabs
        items={[
          { key: 'risks', label: '风险登记', children: <RiskPanel http={http} /> },
          { key: 'changes', label: '变更评审', children: <ChangePanel http={http} /> },
        ]}
      />
    </Card>
  )
}

// ── 风险区：登记 + 跟踪/关闭 ─────────────────────────────────────────

function RiskPanel({ http }: { http: PluginPageProps['http'] }) {
  const [rows, setRows] = useState<Risk[]>([])
  const [loading, setLoading] = useState(false)
  const [creating, setCreating] = useState(false)
  const [closing, setClosing] = useState<Risk | null>(null)
  const [form] = Form.useForm()
  const [closeForm] = Form.useForm()

  const load = useCallback(async () => {
    setLoading(true)
    try {
      setRows((await http.get<Risk[]>('/api/v1/risks').catch(() => [] as Risk[])) ?? [])
    } finally {
      setLoading(false)
    }
  }, [http])

  useEffect(() => { void load() }, [load])

  async function registerRisk(values: { description: string; level: string; mitigation?: string }) {
    try {
      await http.post('/api/v1/risks', {
        description: values.description.trim(),
        level: values.level,
        mitigation: values.mitigation || null,
      })
      message.success('风险已登记')
      setCreating(false)
      form.resetFields()
      await load()
    } catch (cause) {
      showError(cause)
    }
  }

  async function track(risk: Risk) {
    try {
      const updated = await http.put<Risk>(`/api/v1/risks/${risk.id}`, { status: 'TRACKING' })
      setRows((prev) => prev.map((row) => (row.id === risk.id ? { ...row, ...updated } : row)))
      message.success('风险已进入跟踪')
    } catch (cause) {
      showError(cause)
    }
  }

  /** 关闭：closeNote 必填（与后端 1001 双保险，前端先拦一道）。 */
  async function closeRisk(values: { closeNote: string }) {
    if (!closing) {
      return
    }
    if (!values.closeNote.trim()) {
      message.warning('关闭风险必须填写关闭说明')
      return
    }
    try {
      const updated = await http.put<Risk>(`/api/v1/risks/${closing.id}`, {
        status: 'CLOSED',
        closeNote: values.closeNote.trim(),
      })
      setRows((prev) => prev.map((row) => (row.id === closing.id ? { ...row, ...updated } : row)))
      message.success('风险已关闭')
      setClosing(null)
      closeForm.resetFields()
    } catch (cause) {
      showError(cause)
    }
  }

  return (
    <>
      <Space style={{ marginBottom: 12, width: '100%', justifyContent: 'flex-end' }}>
        <Button type="primary" icon={<PlusOutlined />} onClick={() => { form.resetFields(); setCreating(true) }}>
          登记风险
        </Button>
      </Space>
      <Table
        size="small"
        rowKey="id"
        loading={loading}
        dataSource={rows}
        pagination={false}
        locale={{ emptyText: '还没有风险登记' }}
        columns={[
          {
            title: '风险描述', dataIndex: 'description',
            render: (value: string, row) => (
              <Space orientation="vertical" size={0}>
                <Typography.Text>{value}</Typography.Text>
                {row.mitigation ? (
                  <Typography.Text type="secondary" style={{ fontSize: 12 }} ellipsis>
                    缓解：{row.mitigation}
                  </Typography.Text>
                ) : null}
              </Space>
            ),
          },
          { title: '等级', dataIndex: 'level', width: 90, render: (value: string) => (
            <Tag color={LEVEL_META[value] ?? 'default'}>{LEVEL_LABEL[value] ?? value}</Tag>
          ) },
          { title: '状态', dataIndex: 'status', width: 100, render: (value: string) => (
            <Tag color={RISK_STATUS_META[value] ?? 'default'}>{RISK_STATUS_LABEL[value] ?? value}</Tag>
          ) },
          { title: '登记日', dataIndex: 'createTime', width: 110,
            render: (value?: string) => (value ? String(value).slice(0, 10) : '—') },
          {
            title: '操作', key: 'actions', width: 150,
            render: (_, row) => (
              <Space size={4}>
                <Button type="link" size="small" disabled={row.status !== 'OPEN'} onClick={() => void track(row)}>
                  跟踪
                </Button>
                <Button type="link" size="small" disabled={row.status === 'CLOSED'}
                  onClick={() => { closeForm.resetFields(); setClosing(row) }}>
                  关闭
                </Button>
              </Space>
            ),
          },
        ]}
      />

      <Modal title="登记风险" open={creating} onCancel={() => setCreating(false)} onOk={() => form.submit()} destroyOnHidden>
        <Form form={form} layout="vertical" onFinish={registerRisk} initialValues={{ level: 'MID' }}>
          <Form.Item name="description" label="风险描述" rules={[{ required: true, message: '请描述风险' }]}>
            <Input.TextArea rows={2} placeholder="可能发生什么、影响什么" />
          </Form.Item>
          <Form.Item name="level" label="等级" rules={[{ required: true, message: '请选择等级' }]}>
            <Select options={[
              { value: 'HIGH', label: '高' },
              { value: 'MID', label: '中' },
              { value: 'LOW', label: '低' },
            ]} />
          </Form.Item>
          <Form.Item name="mitigation" label="缓解措施">
            <Input.TextArea rows={2} placeholder="打算怎么防 / 怎么接（可选）" />
          </Form.Item>
        </Form>
      </Modal>

      <Modal
        title="关闭风险"
        open={closing !== null}
        onCancel={() => setClosing(null)}
        onOk={() => closeForm.submit()}
        destroyOnHidden
      >
        <Typography.Paragraph type="secondary" style={{ fontSize: 12 }}>
          关闭风险必须填写关闭说明（前端强制 + 后端 1001 双保险）——风险闭环要有审计锚点。
        </Typography.Paragraph>
        {closing && <Typography.Text strong ellipsis>{closing.description}</Typography.Text>}
        <Form form={closeForm} layout="vertical" style={{ marginTop: 8 }} onFinish={closeRisk}>
          <Form.Item name="closeNote" label="关闭说明" rules={[{ required: true, message: '关闭风险必须填写关闭说明' }]}>
            <Input.TextArea rows={2} placeholder="为什么可以关闭：已缓解 / 已发生并处置 / 不再适用" />
          </Form.Item>
        </Form>
      </Modal>
    </>
  )
}

// ── 变更区：提变更 + 批/拒评审 ───────────────────────────────────────

function ChangePanel({ http }: { http: PluginPageProps['http'] }) {
  const [rows, setRows] = useState<ChangeRow[]>([])
  const [loading, setLoading] = useState(false)
  const [creating, setCreating] = useState(false)
  const [reviewing, setReviewing] = useState<ChangeRow | null>(null)
  const [form] = Form.useForm()
  const [reviewForm] = Form.useForm()

  const load = useCallback(async () => {
    setLoading(true)
    try {
      setRows((await http.get<ChangeRow[]>('/api/v1/changes').catch(() => [] as ChangeRow[])) ?? [])
    } finally {
      setLoading(false)
    }
  }, [http])

  useEffect(() => { void load() }, [load])

  async function createChange(values: { content: string; impactText?: string }) {
    try {
      await http.post('/api/v1/changes', {
        content: values.content.trim(),
        impactText: values.impactText || null,
      })
      message.success('变更已提交，待评审')
      setCreating(false)
      form.resetFields()
      await load()
    } catch (cause) {
      showError(cause)
    }
  }

  /** 评审：只有 PENDING 可评（按钮已禁用，提交前再拦一道——后端 1001 兜底并发）。 */
  async function review(values: { conclusion: string; reviewer: string }) {
    if (!reviewing) {
      return
    }
    if (reviewing.conclusion !== 'PENDING') {
      message.warning('该变更已评审，不可再改')
      return
    }
    try {
      const updated = await http.put<ChangeRow>(`/api/v1/changes/${reviewing.id}`, {
        conclusion: values.conclusion,
        reviewer: values.reviewer.trim(),
      })
      setRows((prev) => prev.map((row) => (row.id === reviewing.id ? { ...row, ...updated } : row)))
      message.success(values.conclusion === 'APPROVED' ? '变更已通过' : '变更已驳回')
      setReviewing(null)
      reviewForm.resetFields()
    } catch (cause) {
      showError(cause)
    }
  }

  return (
    <>
      <Space style={{ marginBottom: 12, width: '100%', justifyContent: 'flex-end' }}>
        <Button type="primary" icon={<PlusOutlined />} onClick={() => { form.resetFields(); setCreating(true) }}>
          提变更
        </Button>
      </Space>
      <Table
        size="small"
        rowKey="id"
        loading={loading}
        dataSource={rows}
        pagination={false}
        locale={{ emptyText: '还没有变更记录' }}
        columns={[
          { title: '编号', dataIndex: 'code', width: 90 },
          {
            title: '变更内容', dataIndex: 'content',
            render: (value: string, row) => (
              <Space orientation="vertical" size={0}>
                <Typography.Text>{value}</Typography.Text>
                {row.impactText ? (
                  <Typography.Text type="secondary" style={{ fontSize: 12 }} ellipsis>
                    影响：{row.impactText}
                  </Typography.Text>
                ) : null}
              </Space>
            ),
          },
          { title: '结论', dataIndex: 'conclusion', width: 100, render: (value: string) => (
            <Tag color={CONCLUSION_META[value] ?? 'default'}>{CONCLUSION_LABEL[value] ?? value}</Tag>
          ) },
          { title: '评审人', dataIndex: 'reviewer', width: 110, render: (value?: string) => value || '—' },
          { title: '登记时间', dataIndex: 'createTime', width: 170,
            render: (value?: string) => value || '—' },
          {
            title: '操作', key: 'actions', width: 90,
            render: (_, row) => (
              <Button type="link" size="small" disabled={row.conclusion !== 'PENDING'}
                onClick={() => { reviewForm.resetFields(); setReviewing(row) }}>
                评审
              </Button>
            ),
          },
        ]}
      />

      <Modal title="提变更" open={creating} onCancel={() => setCreating(false)} onOk={() => form.submit()} destroyOnHidden>
        <Form form={form} layout="vertical" onFinish={createChange}>
          <Form.Item name="content" label="变更内容" rules={[{ required: true, message: '请描述变更内容' }]}>
            <Input.TextArea rows={2} placeholder="想改什么、为什么改" />
          </Form.Item>
          <Form.Item name="impactText" label="影响评估">
            <Input.TextArea rows={2} placeholder="影响哪些范围、代价几何（可选）" />
          </Form.Item>
        </Form>
      </Modal>

      <Modal
        title={reviewing ? `评审变更 ${reviewing.code}` : '评审变更'}
        open={reviewing !== null}
        onCancel={() => setReviewing(null)}
        onOk={() => reviewForm.submit()}
        destroyOnHidden
      >
        {reviewing && (
          <Typography.Paragraph type="secondary" style={{ fontSize: 12 }} ellipsis>
            {reviewing.content}
          </Typography.Paragraph>
        )}
        <Form form={reviewForm} layout="vertical" onFinish={review} initialValues={{ conclusion: 'APPROVED' }}>
          <Form.Item name="conclusion" label="评审结论" rules={[{ required: true, message: '请选择结论' }]}>
            <Select options={[
              { value: 'APPROVED', label: '通过' },
              { value: 'REJECTED', label: '驳回' },
            ]} />
          </Form.Item>
          <Form.Item name="reviewer" label="评审人" rules={[{ required: true, message: '请填写评审人' }]}>
            <Input placeholder="评审人姓名" />
          </Form.Item>
        </Form>
        <Typography.Paragraph type="secondary" style={{ fontSize: 12 }}>
          变更只许评审一次：驳回不可复活、通过不可翻案——需要改请重新提一条。
        </Typography.Paragraph>
      </Modal>
    </>
  )
}

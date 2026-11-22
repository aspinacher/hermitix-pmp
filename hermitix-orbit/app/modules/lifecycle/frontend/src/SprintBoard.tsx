import { useCallback, useEffect, useState } from 'react'
import {
  Button, Card, Col, DatePicker, Drawer, Empty, Form, Input, InputNumber, Modal,
  Popconfirm, Row, Space, Statistic, Table, Tag, Typography, message,
} from 'antd'
import { PlusOutlined } from '@ant-design/icons'
import dayjs from 'dayjs'
import { PageTitle, showError } from '@hermitix-orbit/plugin-ui'
import type { PluginPageProps } from '@hermitix-orbit/plugin-ui'

/** 迭代行（sprint.list）：列表 SQL 已带工时合计 hoursTotal 与条数 entryCount。 */
interface Sprint {
  id: number
  name: string
  startDate?: string
  endDate?: string
  goalText?: string
  status: string
  hoursTotal?: number
  entryCount?: number
}

/** 工时登记行（timesheet.list）。 */
interface Timesheet {
  id: number
  member: string
  workDate: string
  hours: number
  note?: string
  cardRef?: string
}

/** 迭代进度聚合（GET .../sprints/{id}/progress）。 */
interface SprintProgress {
  timesheetHours: number
  entries: number
  members: number
  cardLinks: number
}

/** 登记工时的响应：窗口内回行本身；日期超出迭代窗口回 { row, warn }（设计册 §三边界）。 */
type TimesheetPostResult = Timesheet | { row: Timesheet; warn: string }

/** 状态 → Tag 展示（antd 预设语义色，不写死色值）。 */
const STATUS_META: Record<string, { label: string; color: string }> = {
  PLANNED: { label: '未开始', color: 'default' },
  ACTIVE: { label: '进行中', color: 'blue' },
  CLOSED: { label: '已关闭', color: 'green' },
}

/** 状态机下一站：PLANNED→ACTIVE→CLOSED（CLOSED 无下一站）。 */
const NEXT_STATUS: Record<string, string> = { PLANNED: 'ACTIVE', ACTIVE: 'CLOSED' }

/**
 * 迭代与工时（sprint.board，LC-05）：迭代卡片墙 + 工作区抽屉（工时表 / 登记 / 进度汇总）。
 *
 * <p>接口走「裸路径 + 运行时路由表自动补项目前缀」（S-230）。工时登记的日期超出迭代窗口
 * 后端不拒、回执里带 warn 字段——这里用 message.warning 呈现（保存即警示）。</p>
 */
export default function SprintBoard({ http }: PluginPageProps) {
  const [sprints, setSprints] = useState<Sprint[]>([])
  const [loading, setLoading] = useState(false)
  const [creating, setCreating] = useState(false)
  const [flowing, setFlowing] = useState<number | undefined>(undefined)
  const [active, setActive] = useState<Sprint | null>(null)
  const [sheets, setSheets] = useState<Timesheet[]>([])
  const [progress, setProgress] = useState<SprintProgress | null>(null)
  const [sheetsLoading, setSheetsLoading] = useState(false)
  const [createForm] = Form.useForm()
  const [regForm] = Form.useForm()

  const load = useCallback(async () => {
    setLoading(true)
    try {
      setSprints((await http.get<Sprint[]>('/api/v1/sprints').catch(() => [] as Sprint[])) ?? [])
    } finally {
      setLoading(false)
    }
  }, [http])

  useEffect(() => { void load() }, [load])

  /** 打开迭代工作区：并行拉工时表与进度聚合。 */
  const openWorkspace = useCallback(async (sprint: Sprint) => {
    setActive(sprint)
    setSheetsLoading(true)
    setSheets([])
    setProgress(null)
    try {
      const [sheetRows, agg] = await Promise.all([
        http.get<Timesheet[]>(`/api/v1/sprints/${sprint.id}/timesheets`),
        http.get<SprintProgress>(`/api/v1/sprints/${sprint.id}/progress`),
      ])
      setSheets(sheetRows ?? [])
      setProgress(agg ?? null)
    } catch (cause) {
      showError(cause)
    } finally {
      setSheetsLoading(false)
    }
  }, [http])

  async function createSprint(values: { name: string; range?: [dayjs.Dayjs, dayjs.Dayjs]; goalText?: string }) {
    try {
      await http.post('/api/v1/sprints', {
        name: values.name.trim(),
        startDate: values.range?.[0]?.format('YYYY-MM-DD'),
        endDate: values.range?.[1]?.format('YYYY-MM-DD'),
        goalText: values.goalText || null,
      })
      message.success('迭代已创建')
      setCreating(false)
      createForm.resetFields()
      await load()
    } catch (cause) {
      showError(cause)
    }
  }

  /** 状态流转：PUT 回整行，就地更新列表与打开中的工作区。 */
  async function flowStatus(sprint: Sprint) {
    const next = NEXT_STATUS[sprint.status]
    if (!next) {
      return
    }
    setFlowing(sprint.id)
    try {
      const updated = await http.put<Sprint>(`/api/v1/sprints/${sprint.id}`, { status: next })
      setSprints((prev) => prev.map((row) => (row.id === sprint.id ? { ...row, ...updated } : row)))
      setActive((prev) => (prev && prev.id === sprint.id ? { ...prev, ...updated } : prev))
      message.success(`迭代已置为「${STATUS_META[next]?.label ?? next}」`)
    } catch (cause) {
      showError(cause)
    } finally {
      setFlowing(undefined)
    }
  }

  /** 登记工时：响应带 warn（日期超出迭代窗口）时警示，不阻断。 */
  async function registerSheet(values: { member: string; workDate: dayjs.Dayjs; hours: number; note?: string }) {
    if (!active) {
      return
    }
    try {
      const res = await http.post<TimesheetPostResult>(`/api/v1/sprints/${active.id}/timesheets`, {
        member: values.member.trim(),
        workDate: values.workDate.format('YYYY-MM-DD'),
        hours: values.hours,
        note: values.note || null,
      })
      if ('warn' in res && res.warn) {
        message.warning(res.warn)
      } else {
        message.success('工时已登记')
      }
      regForm.resetFields()
      await openWorkspace(active)
      await load()
    } catch (cause) {
      showError(cause)
    }
  }

  async function removeSheet(sheet: Timesheet) {
    if (!active) {
      return
    }
    try {
      await http.del(`/api/v1/sprints/${active.id}/timesheets/${sheet.id}`)
      message.success('已撤销该条登记')
      await openWorkspace(active)
      await load()
    } catch (cause) {
      showError(cause)
    }
  }

  function statusTag(status: string) {
    const meta = STATUS_META[status]
    return <Tag color={meta?.color ?? 'default'}>{meta?.label ?? status}</Tag>
  }

  return (
    <Card
      title={<PageTitle text="迭代与工时" topic="sprint.board" />}
      extra={(
        <Button type="primary" icon={<PlusOutlined />}
          onClick={() => { createForm.resetFields(); setCreating(true) }}>
          新建迭代
        </Button>
      )}
    >
      <Row gutter={[12, 12]}>
        {sprints.map((sprint) => {
          const next = NEXT_STATUS[sprint.status]
          return (
            <Col key={sprint.id} xs={24} md={12} xl={8}>
              <Card
                hoverable
                size="small"
                onClick={() => void openWorkspace(sprint)}
                title={<Space size={8}><Typography.Text strong>{sprint.name}</Typography.Text>{statusTag(sprint.status)}</Space>}
                extra={next && (
                  // 拦住冒泡：点流转按钮不应把工作区抽屉也打开
                  <span onClick={(event) => event.stopPropagation()}>
                    <Popconfirm
                      title={next === 'ACTIVE' ? `开始迭代「${sprint.name}」？` : `关闭迭代「${sprint.name}」？`}
                      onConfirm={() => void flowStatus(sprint)}
                    >
                      <Button type="link" size="small" loading={flowing === sprint.id}>
                        {next === 'ACTIVE' ? '开始迭代' : '关闭迭代'}
                      </Button>
                    </Popconfirm>
                  </span>
                )}
              >
                <Typography.Paragraph type="secondary" style={{ marginBottom: 8 }} ellipsis={{ rows: 2 }}>
                  {sprint.goalText || '未填写迭代目标'}
                </Typography.Paragraph>
                <Space size={16} wrap>
                  <Typography.Text type="secondary">
                    {sprint.startDate ?? '—'} ~ {sprint.endDate ?? '—'}
                  </Typography.Text>
                  <Typography.Text>工时 {sprint.hoursTotal ?? 0} 小时 / {sprint.entryCount ?? 0} 条</Typography.Text>
                </Space>
              </Card>
            </Col>
          )
        })}
      </Row>
      {!loading && sprints.length === 0 && <Empty description="还没有迭代——点右上角「新建迭代」起步" />}

      <Modal
        title="新建迭代"
        open={creating}
        onCancel={() => setCreating(false)}
        onOk={() => createForm.submit()}
        destroyOnHidden
      >
        <Form form={createForm} layout="vertical" onFinish={createSprint}>
          <Form.Item name="name" label="迭代名" rules={[{ required: true, message: '请输入迭代名' }]}>
            <Input placeholder="如 Sprint 2026-W48" />
          </Form.Item>
          <Form.Item name="range" label="起止日期">
            <DatePicker.RangePicker style={{ width: '100%' }} />
          </Form.Item>
          <Form.Item name="goalText" label="迭代目标">
            <Input.TextArea rows={2} placeholder="本期要拿到的结果（可选）" />
          </Form.Item>
        </Form>
      </Modal>

      <Drawer
        title={active ? <Space size={8}>迭代工作区：{active.name}{statusTag(active.status)}</Space> : '迭代工作区'}
        open={active !== null}
        onClose={() => setActive(null)}
        width={920}
        destroyOnHidden
      >
        {active && (
          <>
            <Space size={40} wrap style={{ marginBottom: 16 }}>
              <Statistic title="工时合计（小时）" value={progress?.timesheetHours ?? 0} precision={1} />
              <Statistic title="登记条数" value={progress?.entries ?? 0} />
              <Statistic title="参与人数" value={progress?.members ?? 0} />
              <Statistic title="卡片挂接" value={progress?.cardLinks ?? 0} />
            </Space>
            <Row gutter={16}>
              <Col span={14}>
                <Typography.Text strong>工时明细</Typography.Text>
                <Table
                  size="small"
                  rowKey="id"
                  loading={sheetsLoading}
                  dataSource={sheets}
                  pagination={false}
                  style={{ marginTop: 8 }}
                  locale={{ emptyText: '还没有工时登记' }}
                  columns={[
                    { title: '人员', dataIndex: 'member', width: 90 },
                    { title: '日期', dataIndex: 'workDate', width: 105 },
                    { title: '小时', dataIndex: 'hours', width: 70 },
                    { title: '备注', dataIndex: 'note', ellipsis: true, render: (value?: string) => value || '—' },
                    {
                      title: '操作',
                      width: 70,
                      render: (_, sheet) => (
                        <Popconfirm title="撤销这条工时登记？" onConfirm={() => void removeSheet(sheet)}>
                          <Button type="link" danger size="small">删除</Button>
                        </Popconfirm>
                      ),
                    },
                  ]}
                />
              </Col>
              <Col span={10}>
                <Typography.Text strong>登记工时</Typography.Text>
                <Form
                  form={regForm}
                  layout="vertical"
                  style={{ marginTop: 8 }}
                  onFinish={registerSheet}
                  initialValues={{ workDate: dayjs() }}
                >
                  <Form.Item name="member" label="人员" rules={[{ required: true, message: '请输入人员' }]}>
                    <Input placeholder="如 张三" />
                  </Form.Item>
                  <Form.Item name="workDate" label="日期" rules={[{ required: true, message: '请选择日期' }]}>
                    <DatePicker style={{ width: '100%' }} />
                  </Form.Item>
                  <Form.Item name="hours" label="小时" rules={[{ required: true, message: '请填写小时数' }]}>
                    <InputNumber min={0.5} step={0.5} max={9999.9} style={{ width: '100%' }} placeholder="如 4" />
                  </Form.Item>
                  <Form.Item name="note" label="备注">
                    <Input placeholder="做了什么（可选）" />
                  </Form.Item>
                  <Button type="primary" block onClick={() => regForm.submit()}>登记</Button>
                </Form>
              </Col>
            </Row>
          </>
        )}
      </Drawer>
    </Card>
  )
}

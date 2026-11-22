import { useCallback, useEffect, useState } from 'react'
import { Button, Card, DatePicker, Drawer, Form, Input, Modal, Popconfirm, Select, Space, Tag, Typography, message } from 'antd'
import { type Dayjs } from 'dayjs'
import type { PluginPageProps } from '@hermitix-orbit/plugin-ui'
import { DataTable, PageTitle, showError } from '@hermitix-orbit/plugin-ui'
import type { DataTableColumn } from '@hermitix-orbit/plugin-ui'

/**
 * 发布与检查单（LC-07，路由 release.list，设计册 04 §四）。
 *
 * <p>GET/POST /api/v1/releases；行操作：①落检查单（PRE/DURING/POST 三组，一行一项）
 * POST .../{id}/checks；②检查单抽屉逐项勾选 PUT /api/v1/releases/checks/{cid}
 * （result=2 未过必须填 note——前端拦截 + 后端 1001 双保险）；③收口 POST .../{id}/finalize
 * （未全过时后端 1001 message 带未过项数，showError 原样透出）；④回滚 PUT status=ROLLED_BACK
 * （响应带 rollbackHint 时提示去复盘）。状态机 PLANNED→EXECUTING→SUCCESS|ROLLED_BACK。</p>
 */

/** 发布计划行（release.list 带检查单合计子查询） */
interface ReleaseRow {
  id: number
  version: string
  windowStart?: string
  windowEnd?: string
  scopeText?: string
  rollbackPlan?: string
  status: string
  executor?: string
  checkTotal: number
  checkPassed: number
}

/** 上线检查单项（releaseCheck.list） */
interface ReleaseCheck {
  id: number
  grp: string
  itemText: string
  result: number
  note?: string
  doneBy?: string
  doneAt?: string
}

/** 详情 = 发布行 + checks 数组（PRE→DURING→POST 组序） */
interface ReleaseDetail extends ReleaseRow {
  checks?: ReleaseCheck[]
}

interface CreateValues {
  version: string
  windowStart?: Dayjs
  windowEnd?: Dayjs
  scopeText?: string
  rollbackPlan?: string
}

interface ChecksValues {
  pre?: string
  during?: string
  post?: string
}

const STATUS_COLOR: Record<string, string | undefined> = { PLANNED: undefined, EXECUTING: 'blue', SUCCESS: 'green', ROLLED_BACK: 'red' }
/** 检查项三组中文名 */
const GROUP_LABEL: Record<string, string> = { PRE: '部署前（PRE）', DURING: '部署中（DURING）', POST: '部署后（POST）' }
/** result：0=未勾 1=✅通过 2=❎未过 */
const RESULT_OPTIONS = [
  { value: 0, label: '0 · 未勾' },
  { value: 1, label: '1 · ✅ 通过' },
  { value: 2, label: '2 · ❎ 未过' },
]

export default function ReleaseList({ http, user }: PluginPageProps) {
  const [rows, setRows] = useState<ReleaseRow[]>([])
  const [loading, setLoading] = useState(false)
  const [creating, setCreating] = useState(false)
  const [checksTarget, setChecksTarget] = useState<ReleaseRow | null>(null)
  const [detail, setDetail] = useState<ReleaseDetail | null>(null)
  const [savingCheck, setSavingCheck] = useState<number | null>(null)
  const [acting, setActing] = useState(false)
  const [createForm] = Form.useForm<CreateValues>()
  const [checksForm] = Form.useForm<ChecksValues>()

  const load = useCallback(async () => {
    setLoading(true)
    try {
      setRows((await http.get<ReleaseRow[]>('/api/v1/releases')) ?? [])
    } catch (cause) {
      showError(cause)
    } finally {
      setLoading(false)
    }
  }, [http])

  useEffect(() => { void load() }, [load])

  async function create(values: CreateValues) {
    try {
      await http.post('/api/v1/releases', {
        version: values.version.trim(),
        windowStart: values.windowStart ? values.windowStart.format('YYYY-MM-DD') : undefined,
        windowEnd: values.windowEnd ? values.windowEnd.format('YYYY-MM-DD') : undefined,
        scopeText: values.scopeText,
        rollbackPlan: values.rollbackPlan,
      })
      message.success('发布计划已创建（初始 PLANNED）')
      setCreating(false)
      createForm.resetFields()
      await load()
    } catch (cause) {
      showError(cause)
    }
  }

  /** 打开「落检查单」Modal：先拉详情把已有检查项按组回填（保存会整体覆盖，须让人看见现状） */
  async function openChecksModal(row: ReleaseRow) {
    setChecksTarget(row)
    checksForm.resetFields()
    try {
      const data = await http.get<ReleaseDetail>(`/api/v1/releases/${row.id}`)
      const linesOf = (grp: string) => (data.checks ?? []).filter((c) => c.grp === grp).map((c) => c.itemText)
      checksForm.setFieldsValue({
        pre: linesOf('PRE').join('\n'),
        during: linesOf('DURING').join('\n'),
        post: linesOf('POST').join('\n'),
      })
    } catch {
      // 详情拉不到就留空表单，保存仍可进行
    }
  }

  async function saveChecks(values: ChecksValues) {
    if (!checksTarget) return
    const linesOf = (raw?: string) => (raw ?? '').split('\n').map((line) => line.trim()).filter((line) => line.length > 0)
    const checks = [
      ...linesOf(values.pre).map((itemText) => ({ group: 'PRE', itemText })),
      ...linesOf(values.during).map((itemText) => ({ group: 'DURING', itemText })),
      ...linesOf(values.post).map((itemText) => ({ group: 'POST', itemText })),
    ]
    if (checks.length === 0) {
      message.warning('请至少填写一条检查项')
      return
    }
    setActing(true)
    try {
      await http.post(`/api/v1/releases/${checksTarget.id}/checks`, { checks })
      message.success(`检查单已保存（共 ${checks.length} 项，整体覆盖）`)
      setChecksTarget(null)
      await load()
    } catch (cause) {
      showError(cause)
    } finally {
      setActing(false)
    }
  }

  async function openChecksDrawer(row: ReleaseRow) {
    try {
      setDetail(await http.get<ReleaseDetail>(`/api/v1/releases/${row.id}`))
    } catch (cause) {
      showError(cause)
    }
  }

  async function reloadDetail(id: number) {
    try {
      setDetail(await http.get<ReleaseDetail>(`/api/v1/releases/${id}`))
    } catch (cause) {
      showError(cause)
    }
  }

  function patchCheck(cid: number, patch: Partial<ReleaseCheck>) {
    setDetail((prev) => prev
      ? { ...prev, checks: (prev.checks ?? []).map((check) => (check.id === cid ? { ...check, ...patch } : check)) }
      : prev)
  }

  async function saveCheck(check: ReleaseCheck) {
    if (!detail) return
    if (check.result === 2 && !(check.note ?? '').trim()) {
      message.warning('❎ 未过必须填写备注（未过原因必须留痕）——与后端校验一致')
      return
    }
    setSavingCheck(check.id)
    try {
      await http.put(`/api/v1/releases/checks/${check.id}`, { result: check.result, note: check.note ?? '' })
      message.success('检查项已保存（勾选留痕 done_by / done_at）')
      await reloadDetail(detail.id)
      await load()
    } catch (cause) {
      showError(cause)
    } finally {
      setSavingCheck(null)
    }
  }

  async function transition(row: ReleaseRow, status: 'EXECUTING' | 'ROLLED_BACK') {
    setActing(true)
    try {
      const res = await http.put<{ rollbackHint?: string }>(`/api/v1/releases/${row.id}`, { status })
      if (status === 'ROLLED_BACK') {
        message.info(res?.rollbackHint ?? `发布 ${row.version} 已回滚`)
      } else {
        message.success(`发布 ${row.version} 开始执行`)
      }
      await load()
    } catch (cause) {
      showError(cause)
    } finally {
      setActing(false)
    }
  }

  async function finalize(row: ReleaseRow) {
    setActing(true)
    try {
      await http.post(`/api/v1/releases/${row.id}/finalize`, {})
      message.success(`发布 ${row.version} 已收口为 SUCCESS`)
      await load()
    } catch (cause) {
      // 后端 1001 的 message 直接带「存在 N 项检查未全部通过」——原样透出给用户
      showError(cause)
    } finally {
      setActing(false)
    }
  }

  const columns: DataTableColumn<ReleaseRow>[] = [
    { title: '版本', dataIndex: 'version', sortable: true, width: 140 },
    {
      title: '窗口', key: 'window', width: 200,
      render: (_, row) => (row.windowStart || row.windowEnd) ? `${row.windowStart ?? '?'} ~ ${row.windowEnd ?? '?'}` : '—',
    },
    {
      title: '状态', dataIndex: 'status', sortable: true, width: 130,
      render: (value: string) => <Tag color={STATUS_COLOR[value]}>{value}</Tag>,
    },
    {
      title: '检查进度', key: 'progress', width: 110, align: 'right',
      sortable: (a, b) => a.checkPassed - b.checkPassed,
      render: (_, row) => (row.checkTotal === 0 ? '—' : `${row.checkPassed}/${row.checkTotal}`),
    },
    { title: '范围', dataIndex: 'scopeText', ellipsis: true, render: (value?: string) => value ?? '—' },
    {
      title: '操作', key: 'ops', width: 330, resizable: false, alwaysShow: true, fixed: 'right',
      render: (_, row) => (
        <Space size={0} wrap>
          <Button type="link" size="small" onClick={() => void openChecksModal(row)}>落检查单</Button>
          <Button type="link" size="small" onClick={() => void openChecksDrawer(row)}>检查单</Button>
          {row.status === 'PLANNED' && (
            <Button type="link" size="small" disabled={acting} onClick={() => void transition(row, 'EXECUTING')}>开始执行</Button>
          )}
          {row.status === 'EXECUTING' && (
            <>
              <Button type="link" size="small" disabled={acting} onClick={() => void finalize(row)}>收口</Button>
              <Popconfirm title="确认回滚该发布？回滚后请在复盘（LC-10）登记复盘记录。" onConfirm={() => void transition(row, 'ROLLED_BACK')}>
                <Button type="link" size="small" danger disabled={acting}>回滚</Button>
              </Popconfirm>
            </>
          )}
        </Space>
      ),
    },
  ]

  return (
    <Card
      title={<PageTitle text="发布与检查单" topic="release.list" />}
      extra={<Button type="primary" onClick={() => setCreating(true)}>新建发布</Button>}
    >
      <DataTable<ReleaseRow>
        tableKey="lifecycle.releases"
        user={user}
        rowKey="id"
        columns={columns}
        dataSource={rows}
        loading={loading}
        pagination={{ showSizeChanger: true, showTotal: (count) => `共 ${count} 条` }}
      />

      <Modal
        title="新建发布"
        open={creating}
        onCancel={() => setCreating(false)}
        onOk={() => createForm.submit()}
        destroyOnHidden
      >
        <Form form={createForm} layout="vertical" onFinish={create}>
          <Form.Item name="version" label="版本号" rules={[{ required: true, message: '请输入发布版本号' }]}>
            <Input placeholder="如：v2.3.0" />
          </Form.Item>
          <Space size={12} style={{ display: 'flex' }}>
            <Form.Item name="windowStart" label="窗口开始">
              <DatePicker placeholder="发布窗口开始" />
            </Form.Item>
            <Form.Item name="windowEnd" label="窗口结束">
              <DatePicker placeholder="发布窗口结束" />
            </Form.Item>
          </Space>
          <Form.Item name="scopeText" label="发布范围">
            <Input.TextArea rows={3} placeholder="本次发布包含的变更范围" />
          </Form.Item>
          <Form.Item name="rollbackPlan" label="回滚预案">
            <Input.TextArea rows={3} placeholder="出问题时的回滚步骤" />
          </Form.Item>
        </Form>
      </Modal>

      <Modal
        title={checksTarget ? `落检查单 · ${checksTarget.version}` : '落检查单'}
        open={checksTarget !== null}
        onCancel={() => setChecksTarget(null)}
        onOk={() => checksForm.submit()}
        confirmLoading={acting}
        width={560}
        forceRender
      >
        <Form form={checksForm} layout="vertical" onFinish={saveChecks}>
          <Form.Item name="pre" label="部署前（PRE）">
            <Input.TextArea rows={4} placeholder={'一行一项，如：\n数据库变更脚本已评审\n回滚脚本可执行'} />
          </Form.Item>
          <Form.Item name="during" label="部署中（DURING）">
            <Input.TextArea rows={4} placeholder={'一行一项，如：\n服务健康检查通过'} />
          </Form.Item>
          <Form.Item name="post" label="部署后（POST）">
            <Input.TextArea rows={4} placeholder={'一行一项，如：\n核心交易回归通过'} />
          </Form.Item>
        </Form>
        <Typography.Text type="secondary">保存会整体覆盖该发布已有的检查单。</Typography.Text>
      </Modal>

      <Drawer
        title={detail ? `上线检查单 · ${detail.version}` : '上线检查单'}
        open={detail !== null}
        onClose={() => setDetail(null)}
        width={680}
      >
        {detail && (
          <>
            <Typography.Paragraph type="secondary" style={{ fontSize: 12 }}>
              逐项勾选留痕：1=✅ 通过，2=❎ 未过（未过必须填备注），0=未勾。全部 ✅ 后才能收口。
            </Typography.Paragraph>
            {(['PRE', 'DURING', 'POST'] as const).map((grp) => {
              const groupChecks = (detail.checks ?? []).filter((check) => check.grp === grp)
              return (
                <div key={grp} style={{ marginBottom: 16 }}>
                  <Typography.Title level={5}>{GROUP_LABEL[grp]}（{groupChecks.length} 项）</Typography.Title>
                  {groupChecks.length === 0 && <Typography.Text type="secondary">该组暂无检查项——用「落检查单」补录。</Typography.Text>}
                  {groupChecks.map((check) => (
                    <div key={check.id} style={{ display: 'flex', gap: 8, alignItems: 'center', marginBottom: 8 }}>
                      <Typography.Text style={{ flex: 1 }} ellipsis>{check.itemText}</Typography.Text>
                      <Select
                        value={check.result}
                        options={RESULT_OPTIONS}
                        style={{ width: 130 }}
                        onChange={(value) => patchCheck(check.id, { result: value })}
                      />
                      <Input
                        placeholder="备注（未过必填）"
                        style={{ width: 200 }}
                        value={check.note ?? ''}
                        onChange={(event) => patchCheck(check.id, { note: event.target.value })}
                      />
                      <Button size="small" type="primary" loading={savingCheck === check.id} onClick={() => void saveCheck(check)}>
                        保存
                      </Button>
                    </div>
                  ))}
                  {groupChecks.some((check) => check.doneBy) && (
                    <Typography.Text type="secondary" style={{ fontSize: 12 }}>
                      最近勾选：{groupChecks.filter((check) => check.doneBy).map((check) => `${check.doneBy}`).join('、')}
                    </Typography.Text>
                  )}
                </div>
              )
            })}
          </>
        )}
      </Drawer>
    </Card>
  )
}

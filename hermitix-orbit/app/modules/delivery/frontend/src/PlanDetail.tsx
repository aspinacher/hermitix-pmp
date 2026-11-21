import { useCallback, useEffect, useState } from 'react'
import { Alert, Button, Card, Descriptions, Form, Input, Modal, Select, Space, Switch, Tag, Typography, message } from 'antd'
import { runtimeConfig, MarkdownEditor, MarkdownView, showError } from '@hermitix-orbit/plugin-ui'
import type { PluginPageProps } from '@hermitix-orbit/plugin-ui'
import type { TestPlan } from './PlanList'

/** 外部触发令牌（H-11）：开启后外部 POST 到 hook 地址即触发本计划执行 */
interface Hook {
  enabled: boolean
  token?: string | null
  branchFilter?: string | null
  /** 仅前端用：置 true 保存时会换新令牌 */
  rotateToken?: boolean
}

/** cron 实时预览（S-44）：`GET /api/v1/system/scheduler/next-runs` */
interface CronPreview {
  valid: boolean
  next?: string[]
  error?: string
}

/**
 * 计划详情。
 *
 * <p>`GET/PUT /api/v1/plans/{id}` + `POST /api/v1/plans/{id}/execute`（手动触发一次执行）。
 * 用例列表、执行策略与调度配置在这里只读呈现——结构化编辑留待后续。</p>
 *
 * <p>**外部触发（H-11）**：`GET/PUT /api/v1/plans/{id}/hook`——开启后得到 hook token，
 * 代码提交 / MR 合并等事件 POST 到 `/api/v1/hooks/plans/{token}` 即触发执行（匿名，token 即凭据）。</p>
 */
export default function PlanDetail({ http, params, navigate, hasPermission }: PluginPageProps) {
  const id = params.id
  const [detail, setDetail] = useState<TestPlan | null>(null)
  const [error, setError] = useState<string | null>(null)
  const [loading, setLoading] = useState(true)
  const [editing, setEditing] = useState(false)
  const [saving, setSaving] = useState(false)
  const [running, setRunning] = useState(false)
  const [hook, setHook] = useState<Hook>({ enabled: false })
  const [savingHook, setSavingHook] = useState(false)
  const [form] = Form.useForm()

  const canManage = hasPermission('plan:manage')

  // cron 实时预览（S-44）：边填边验，写错当场红字——不再「保存后静默返 false」
  const [cronPreview, setCronPreview] = useState<CronPreview | null>(null)
  const cronValue = Form.useWatch<string>('cronExpression', form)
  useEffect(() => {
    const value = (cronValue ?? '').trim()
    if (!value) {
      setCronPreview(null)
      return
    }
    const timer = window.setTimeout(async () => {
      try {
        setCronPreview(await http.get<CronPreview>('/api/v1/system/scheduler/next-runs', { cron: value }))
      } catch {
        setCronPreview(null)
      }
    }, 400)
    return () => window.clearTimeout(timer)
  }, [cronValue, http])

  const reload = useCallback(async () => {
    if (id) {
      setDetail(await http.get<TestPlan>(`/api/v1/plans/${id}`))
    }
  }, [http, id])

  useEffect(() => {
    if (!id) {
      setError('缺少计划 ID')
      setLoading(false)
      return
    }
    setLoading(true)
    // 手动触发需要 plan:manage，故只在有权限时拉取（后端也会再校验一次）
    http
      .get<TestPlan>(`/api/v1/plans/${id}`)
      .then(setDetail)
      .catch((cause: Error) => setError(cause.message))
      .finally(() => setLoading(false))
  }, [http, id])

  // 外部触发配置：需 plan:manage（token 即凭据），无权限不拉
  useEffect(() => {
    if (canManage && id) {
      http
        .get<Hook>(`/api/v1/plans/${id}/hook`)
        .then((data) => setHook({ ...data, rotateToken: false }))
        .catch(() => undefined)
    }
  }, [http, id, canManage])

  async function saveHook() {
    setSavingHook(true)
    try {
      const data = await http.put<Hook>(`/api/v1/plans/${id}/hook`, {
        enabled: hook.enabled,
        branchFilter: hook.branchFilter ?? null,
        rotateToken: Boolean(hook.rotateToken),
      })
      setHook({ ...data, rotateToken: false })
      message.success('已保存外部触发配置')
    } catch (cause) {
      showError(cause)
    } finally {
      setSavingHook(false)
    }
  }

  // S-232 P1 分离部署：webhook 语义上是**后端**地址——分离后不能拼前端 origin；
    // 同源（apiBase 空）时保持原行为（拼当前 origin）。
    const backendBase = runtimeConfig().apiBase || window.location.origin
    const hookUrl = hook.token ? `${backendBase}/api/v1/hooks/plans/${hook.token}` : ''

  function copyHookUrl() {
    if (!hookUrl) {
      return
    }
    void navigator.clipboard?.writeText(hookUrl).then(
      () => message.success('已复制触发地址'),
      () => message.warning('复制失败，请手动选择复制'),
    )
  }

  async function execute() {
    if (!detail) {
      return
    }
    setRunning(true)
    try {
      const result = await http.post<{ executionId?: string }>(`/api/v1/plans/${detail.id}/execute`, {
        triggerType: 'MANUAL',
      })
      message.success(`已触发执行${result?.executionId ? `：${result.executionId}` : ''}`)
    } catch (cause) {
      showError(cause)
    } finally {
      setRunning(false)
    }
  }

  async function save(values: Partial<TestPlan>) {
    if (!detail) {
      return
    }
    setSaving(true)
    try {
      await http.put(`/api/v1/plans/${detail.id}`, { ...detail, ...values })
      message.success('已更新')
      setEditing(false)
      await reload()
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
        message="读取计划失败"
        description={error}
        action={
          <Button size="small" onClick={() => navigate('/plans')}>
            返回列表
          </Button>
        }
      />
    )
  }

  return (
    <Card
      title={detail ? `计划详情：${detail.name}` : '计划详情'}
      loading={loading}
      extra={
        <Space>
          <Button onClick={() => navigate('/plans')}>返回列表</Button>
          {canManage && detail && (
            <Button loading={running} onClick={() => void execute()}>
              立即执行
            </Button>
          )}
          {canManage && detail && (
            <Button
              type="primary"
              onClick={() => {
                form.setFieldsValue({
                  name: detail.name,
                  cronExpression: detail.cronExpression,
                  status: detail.status ?? 'DRAFT',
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
            { key: 'name', label: '计划名称', children: detail.name },
            {
              key: 'cases',
              label: '关联用例',
              children: (
                <Space size={4} wrap>
                  <Tag>共 {detail.caseCount ?? detail.caseIds?.length ?? 0} 条</Tag>
                  {(detail.caseIds ?? []).slice(0, 12).map((caseId) => (
                    <Tag key={caseId} color="blue">
                      #{caseId}
                    </Tag>
                  ))}
                  {(detail.caseIds?.length ?? 0) > 12 ? (
                    <Typography.Text type="secondary">…</Typography.Text>
                  ) : null}
                </Space>
              ),
            },
            {
              key: 'schedule',
              label: '调度',
              children:
                detail.scheduleType === 'CRON' ? (
                  <Typography.Text code>{detail.cronExpression ?? '—'}</Typography.Text>
                ) : (
                  '手动触发'
                ),
            },
            { key: 'creator', label: '创建人', children: detail.creator || '—' },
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

      {canManage && detail && (
        <Card size="small" title="外部触发（Webhook）" style={{ marginTop: 16 }}>
          <Space orientation="vertical" size={10} style={{ display: 'flex' }}>
            <Space size={8}>
              <Switch checked={hook.enabled}
                onChange={(value) => setHook((prev) => ({ ...prev, enabled: value }))} />
              <Typography.Text type="secondary">
                开启后，代码提交 / MR 合并等事件 POST 到下面的地址即触发本计划执行
              </Typography.Text>
            </Space>
            <Space.Compact style={{ width: '100%', maxWidth: 620 }}>
              <Input readOnly value={hookUrl}
                addonBefore="POST"
                placeholder="开启并保存后生成触发地址" />
              <Button onClick={copyHookUrl} disabled={!hookUrl}>复制</Button>
            </Space.Compact>
            <Space size={8} wrap>
              <Typography.Text type="secondary">分支过滤</Typography.Text>
              <Input style={{ width: 240 }} placeholder="如 main；留空 = 不限制"
                value={hook.branchFilter ?? ''}
                onChange={(event) => setHook((prev) => ({ ...prev, branchFilter: event.target.value }))} />
              <Button onClick={() => setHook((prev) => ({ ...prev, rotateToken: true }))}>换令牌</Button>
              {hook.rotateToken && <Tag color="orange">保存后旧地址失效</Tag>}
            </Space>
            <Space size={8}>
              <Button type="primary" loading={savingHook} onClick={() => void saveHook()}>保存</Button>
              <Typography.Text type="secondary" style={{ fontSize: 12 }}>
                请求体可带 {'{"ref":"refs/heads/main"}'}；token 即凭据，请勿外泄
              </Typography.Text>
            </Space>
          </Space>
        </Card>
      )}

      <Modal
        title="编辑计划"
        open={editing}
        onCancel={() => setEditing(false)}
        confirmLoading={saving}
        onOk={() => form.submit()}
        destroyOnHidden
      >
        <Form form={form} layout="vertical" onFinish={save}>
          <Form.Item name="name" label="计划名称" rules={[{ required: true, message: '请输入计划名称' }]}>
            <Input id="name" />
          </Form.Item>
          <Form.Item name="cronExpression" label="Cron 表达式" extra="留空表示仅手动触发">
            <Input id="cronExpression" placeholder="如 0 0 2 * * ?" />
          </Form.Item>
          {cronValue?.trim() && cronPreview ? (
            cronPreview.valid ? (
              <Typography.Text type="secondary" style={{ fontSize: 12, display: 'block', marginTop: -16, marginBottom: 12 }}>
                接下来 5 次：{(cronPreview.next ?? []).join(' · ') || '（无）'}
              </Typography.Text>
            ) : (
              <Typography.Text type="danger" style={{ fontSize: 12, display: 'block', marginTop: -16, marginBottom: 12 }}>
                Cron 表达式无效：{cronPreview.error}
              </Typography.Text>
            )
          ) : null}
          <Form.Item name="status" label="状态" extra="只有「生效」的定时计划会被按时执行">
            <Select id="status" options={[
              { value: 'DRAFT', label: '草稿' },
              { value: 'ACTIVE', label: '生效' },
              { value: 'PAUSED', label: '暂停' },
              { value: 'ARCHIVED', label: '归档' },
            ]} />
          </Form.Item>
          <Form.Item name="description" label="描述" getValueFromEvent={(value: string) => value}>
            <MarkdownEditor />
          </Form.Item>
        </Form>
      </Modal>
    </Card>
  )
}

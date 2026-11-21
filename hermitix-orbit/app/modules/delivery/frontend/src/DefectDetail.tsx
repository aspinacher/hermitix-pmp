import { useCallback, useEffect, useState } from 'react'
import { useSearchParams } from 'react-router-dom'
import {
  DEFECT_STATUS, DEFAULT_CATEGORIES, DEFAULT_SEVERITY, DEFAULT_PRIORITY, DEFAULT_SOURCES, DEFAULT_REPROS,
  DEFAULT_DEFECT_STATUSES, DEFAULT_DEFECT_ENVIRONMENTS, PRIORITY_LABEL, SEVERITY_COLOR, WORK_TYPE_LABEL,
} from './defectConstants'
import { parseOptions, type Defect } from './DefectList'
import { MarkdownEditor, MarkdownView, useOptions, showError, type PluginPageProps } from '@hermitix-orbit/plugin-ui'
import {
  Alert, AutoComplete, Button, Card, Col, DatePicker, Descriptions, Divider, Form, Input, Modal, Row, Select, Space, Steps, Tabs, Tag,
  Typography, Upload, message,
} from 'antd'
import { UploadOutlined } from '@ant-design/icons'
import dayjs from 'dayjs'

/**
 * 缺陷详情。
 *
 * <p>`GET /api/v1/defects/{id}` + `PUT`（编辑）+ `GET /api/v1/defects/{id}/transitions`（可用流转）
 * 与 `POST /api/v1/defects/{id}/transition`（执行流转）。</p>
 *
 * <p>**可用流转由后端给**：状态机在服务端，前端只把后端返回的目标状态列出来，避免前后端各写一套。
 * 后端不可用时退化为空列表，但编辑与查看照常。</p>
 */
interface Transition {
  targetStatus: string
  label?: string
}

/** 缺陷附件（任意格式）：本体走内核上传口，这里只记关联与元数据；`url` 匿名可取回。 */
interface DefectAttachment {
  id: number
  token: string
  filename?: string | null
  contentType?: string | null
  size: number
  uploader?: string | null
  createTime?: string
  url: string
}

/** 缺陷主流程（线性）：新建 → 已指派 → 修复中 → 已验证 → 已关闭。REOPENED 是分支，另行提示。 */
const DEFECT_FLOW = ['NEW', 'ASSIGNED', 'FIXING', 'VERIFIED', 'CLOSED'] as const
/** 状态中文名（流程图与提示用），与后端状态机一致。 */
const DEFECT_STATUS_LABEL: Record<string, string> = {
  NEW: '新建', ASSIGNED: '已指派', FIXING: '修复中', VERIFIED: '已验证', CLOSED: '已关闭', REOPENED: '已重开',
}

/** 多行文本渲染（保留换行）；空值显示「—」。 */
function paragraph(value?: string) {
  return <MarkdownView value={value} />
}

/** 字节数 → 人类可读（附件大小展示）。 */
function formatSize(bytes: number): string {
  if (!bytes) return '0 B'
  const units = ['B', 'KB', 'MB', 'GB']
  let value = bytes
  let index = 0
  while (value >= 1024 && index < units.length - 1) {
    value /= 1024
    index += 1
  }
  return `${value.toFixed(index === 0 ? 0 : 1)} ${units[index]}`
}

export default function DefectDetail({ http, params, navigate, hasPermission, workType }: PluginPageProps) {
  const id = params.id
  // 状态显示名 / 环境候选：平台字典可自定义（`defect.status.options` / `defect.environment.options`）
  const { options: statusOptions } = useOptions(http, 'defect.status.options', DEFAULT_DEFECT_STATUSES)
  const { options: environmentOptions } = useOptions(http, 'defect.environment.options', DEFAULT_DEFECT_ENVIRONMENTS)
  const statusLabel = (value?: string) => statusOptions.find((option) => option.value === value)?.label
    ?? DEFECT_STATUS_LABEL[value ?? ''] ?? value
  const [detail, setDetail] = useState<Defect | null>(null)
  const [transitions, setTransitions] = useState<Transition[]>([])
  const [error, setError] = useState<string | null>(null)
  const [loading, setLoading] = useState(true)
  const [editing, setEditing] = useState(false)
  const [saving, setSaving] = useState(false)
  const [transitioning, setTransitioning] = useState<string | null>(null)
  const [flowOpen, setFlowOpen] = useState(false)
  /** 项目成员（处理人展示） */
  const [members, setMembers] = useState<{ userId: number; username: string; nickname?: string }[]>([])
  /** 关联对象弹窗 */
  const [linkOpen, setLinkOpen] = useState(false)
  const [form] = Form.useForm()
  const [linkForm] = Form.useForm()
  /** 外部工单链接（H-7）：推送成功后记下工单号 / 链接 */
  const [external, setExternal] = useState<{ externalKey?: string; externalUrl?: string; state?: string }>({})
  const [pushing, setPushing] = useState(false)

  /** 缺陷附件（任意格式：日志 / 录屏 / 抓包…） */
  const [attachments, setAttachments] = useState<DefectAttachment[]>([])
  const [uploading, setUploading] = useState(false)

  const canManage = hasPermission('defect:manage')
  const [searchParams] = useSearchParams()
  /** 项目范围入口（列表页「当前项目」点详情带 `?scope=project`）且确有该权限 */
  const projectScope = searchParams.get('scope') === 'project' && hasPermission('defect:view:project')
  /** 该缺陷不属于当前工作类型、经**项目接口**取到（只读；编辑 / 流转要切回它所属的工作类型） */
  const [viaProject, setViaProject] = useState(false)
  const [categoryOptions, setCategoryOptions] = useState(parseOptions(undefined, DEFAULT_CATEGORIES))
  /** 严重程度 / 紧急程度选项：与列表页同源（基础配置可改） */
  const [severityOptions, setSeverityOptions] = useState(parseOptions(undefined, DEFAULT_SEVERITY))
  const [priorityOptions, setPriorityOptions] = useState(parseOptions(undefined, DEFAULT_PRIORITY, PRIORITY_LABEL))
  const [sourceOptions, setSourceOptions] = useState(parseOptions(undefined, DEFAULT_SOURCES))
  const [reproOptions, setReproOptions] = useState(parseOptions(undefined, DEFAULT_REPROS))
  /** 可改吗：有维护权限、且不是跨工作类型的只读视角 */
  const editable = canManage && !viaProject

  // 外部工单链接（H-7）：非跨工作类型视角才取（跨类型走只读的项目接口）
  useEffect(() => {
    if (viaProject) {
      setExternal({})
      return
    }
    http.get<{ externalKey?: string; externalUrl?: string }>(`/api/v1/defects/${id}/external`)
      .then((value) => setExternal(value ?? {}))
      .catch(() => setExternal({}))
  }, [http, id, viaProject])

  /** 同步到外部系统（推送；成功后回链） */
  async function pushExternal() {
    setPushing(true)
    try {
      setExternal(await http.post<{ externalKey?: string; externalUrl?: string }>(`/api/v1/defects/${id}/external`, {}))
      message.success('已同步到外部系统')
    } catch (cause) {
      showError(cause)
    } finally {
      setPushing(false)
    }
  }

  // 严重程度 / 紧急程度：基础配置可改；缺陷类型改为**按工作类型的字典**（与列表页同源），
  // 取不到退回基础配置 / 内置默认
  useEffect(() => {
    http.get<Record<string, string>>('/api/v1/system/config')
      .then((config) => {
        setCategoryOptions(parseOptions(config['defect.category.options'], DEFAULT_CATEGORIES))
        setSeverityOptions(parseOptions(config['defect.severity.options'], DEFAULT_SEVERITY))
        setPriorityOptions(parseOptions(config['defect.priority.options'], DEFAULT_PRIORITY, PRIORITY_LABEL))
        setSourceOptions(parseOptions(config['defect.source.options'], DEFAULT_SOURCES))
        setReproOptions(parseOptions(config['defect.repro.options'], DEFAULT_REPROS))
      })
      .catch(() => undefined)
    http.get<{ id: number; name: string; enabled: number }[]>('/api/v1/defect-categories',
      { workType: detail?.workType ?? workType ?? 'functional' })
      .then((items) => {
        const usable = (items ?? []).filter((item) => item.enabled !== 0)
        if (usable.length > 0) {
          setCategoryOptions(usable.map((item) => ({ value: item.name, label: item.name })))
        }
      })
      .catch(() => undefined)
  }, [http, detail?.workType, workType])

  const reload = useCallback(async () => {
    if (!id) {
      return
    }
    setDetail(await http.get<Defect>(`/api/v1/defects/${id}`))
  }, [http, id])

  useEffect(() => {
    if (!id) {
      setError('缺少缺陷 ID')
      setLoading(false)
      return
    }
    setLoading(true)
    // 流转选项是锦上添花，拿不到不影响查看（跨工作类型时取不到，自然为空）
    http.get<Transition[]>(`/api/v1/defects/${id}/transitions`)
      .catch(() => [] as Transition[])
      .then((options) => setTransitions(options ?? []))
    http.get<Defect>(`/api/v1/defects/${id}`)
      .then((defect) => { setDetail(defect); setViaProject(false) })
      .catch(async (cause: Error) => {
        // 当前工作类型取不到：可能是别的工作类型的缺陷——有项目范围权限时经项目接口再看一眼（只读）
        if (projectScope) {
          try {
            const defect = await http.get<Defect>(`/api/v1/project-defects/${id}`)
            setDetail(defect)
            setViaProject(true)
            return
          } catch {
            /* 落回原错误 */
          }
        }
        setError(cause.message)
      })
      .finally(() => setLoading(false))
  }, [http, id, projectScope])

  // 项目成员（处理人展示用）
  useEffect(() => {
    http.get<{ userId: number; username: string; nickname?: string }[]>('/api/v1/members')
      .then((data) => setMembers(data ?? []))
      .catch(() => setMembers([]))
  }, [http])

  /** 状态流转：可能需要填一段说明（如开始修复、验证不通过） */
  const runTransition = useCallback(
    async (targetStatus: string, comment?: string) => {
      if (!detail) {
        return
      }
      setTransitioning(targetStatus)
      try {
        await http.post(`/api/v1/defects/${detail.id}/transition`, { targetStatus, comment })
        message.success(`已流转到「${targetStatus}」`)
        await reload()
        setTransitions(await http.get<Transition[]>(`/api/v1/defects/${detail.id}/transitions`).catch(() => []))
      } catch (cause) {
        showError(cause)
      } finally {
        setTransitioning(null)
      }
    },
    [detail, http, reload],
  )

  async function save(values: Partial<Defect> & { dueDate?: unknown }) {
    if (!detail) {
      return
    }
    setSaving(true)
    // 截止日期用 DatePicker（dayjs）——落库前转成日期字符串
    const payload = {
      ...detail, ...values,
      dueDate: values.dueDate ? dayjs(values.dueDate as never).format('YYYY-MM-DD') : null,
    }
    try {
      await http.put(`/api/v1/defects/${detail.id}`, payload)
      message.success('已更新')
      setEditing(false)
      await reload()
    } catch (cause) {
      showError(cause)
    } finally {
      setSaving(false)
    }
  }

  /** 处理人展示名（按成员 id 找；找不到回落旧的文本 assignee） */
  const assigneeLabel = detail?.assigneeId
    ? members.find((member) => member.userId === detail.assigneeId)
    : undefined
  const linkLabel = (refType: string) => (refType === 'PERF_EXECUTION' ? '测试记录' : '测试用例')
  const linkPath = (refType: string, refId: number) =>
    (refType === 'PERF_EXECUTION' ? `/perf/records/${refId}` : `/cases/${refId}`)

  /** 关联 / 取消关联测试记录、用例 */
  async function addLink(values: { refType: string; refId: number }) {
    if (!detail) return
    try {
      await http.post(`/api/v1/defects/${detail.id}/links`, values)
      message.success('已关联')
      setLinkOpen(false)
      linkForm.resetFields()
      await reload()
    } catch (cause) { showError(cause) }
  }
  async function removeLink(linkId: number) {
    if (!detail) return
    try {
      await http.del(`/api/v1/defects/${detail.id}/links/${linkId}`)
      message.success('已取消关联')
      await reload()
    } catch (cause) { showError(cause) }
  }

  /** 加载附件列表（拿不到当空）。 */
  const loadAttachments = useCallback(async () => {
    if (!id) return
    try {
      setAttachments(await http.get<DefectAttachment[]>(`/api/v1/defects/${id}/attachments`))
    } catch {
      setAttachments([])
    }
  }, [http, id])

  useEffect(() => { void loadAttachments() }, [loadAttachments])

  /** 上传附件：先经**内核上传口**落库，再把 token 关联到缺陷（复用同一份上传能力）。 */
  async function uploadAttachment(file: File) {
    if (!detail) return
    setUploading(true)
    try {
      const uploaded = await http.upload<{ token: string; filename: string; contentType: string; size: number }>(
        '/api/v1/me/uploads', file)
      await http.post(`/api/v1/defects/${detail.id}/attachments`, {
        token: uploaded.token,
        filename: uploaded.filename,
        contentType: uploaded.contentType,
        size: uploaded.size,
      })
      message.success('附件已上传')
      await loadAttachments()
    } catch (cause) {
      showError(cause)
    } finally {
      setUploading(false)
    }
  }

  async function removeAttachment(attachmentId: number) {
    if (!detail) return
    try {
      await http.del(`/api/v1/defects/${detail.id}/attachments/${attachmentId}`)
      message.success('附件已删除')
      await loadAttachments()
    } catch (cause) { showError(cause) }
  }

  if (error) {
    return (
      <Alert
        type="error"
        showIcon
        message="读取缺陷失败"
        description={error}
        action={
          <Button size="small" onClick={() => navigate('/defects')}>
            返回列表
          </Button>
        }
      />
    )
  }

  return (
    <Card
      title={detail ? `缺陷详情：${detail.title}` : '缺陷详情'}
      loading={loading}
      size="small"
      extra={
        <Space wrap>
          <Button onClick={() => navigate('/defects')}>返回列表</Button>
          <Button onClick={() => setFlowOpen(true)}>查看流转</Button>
          {/* 流转按钮由后端给的可用目标状态驱动 */}
          {editable &&
            transitions.map((transition) => (
              <Button
                key={transition.targetStatus}
                loading={transitioning === transition.targetStatus}
                onClick={() => void runTransition(transition.targetStatus)}
              >
                {transition.label ?? `流转到 ${transition.targetStatus}`}
              </Button>
            ))}
          {editable && detail && (
            <Button
              type="primary"
              onClick={() => {
                form.setFieldsValue({
                  title: detail.title,
                  category: detail.category,
                  module: detail.module,
                  source: detail.source,
                  severity: detail.severity,
                  priority: detail.priority,
                  reproChance: detail.reproChance,
                  assigneeId: detail.assigneeId,
                  version: detail.version,
                  fixVersion: detail.fixVersion,
                  environment: detail.environment,
                  dueDate: detail.dueDate ? dayjs(detail.dueDate) : undefined,
                  tags: detail.tags,
                  steps: detail.steps,
                  expected: detail.expected,
                  actual: detail.actual,
                  resolution: detail.resolution,
                  description: detail.description,
                })
                setEditing(true)
              }}
            >
              编辑
            </Button>
          )}
          {editable && (
            <Button onClick={() => void pushExternal()} loading={pushing}>同步到外部</Button>
          )}
          {external.externalUrl && (
            <Typography.Link href={external.externalUrl} target="_blank" rel="noreferrer">
              外部工单 #{external.externalKey}
            </Typography.Link>
          )}
        </Space>
      }
    >
      {viaProject && (
        <Alert
          type="info"
          showIcon
          style={{ marginBottom: 12 }}
          message={`该缺陷属于「${WORK_TYPE_LABEL[detail?.workType ?? ''] ?? detail?.workType ?? '其他工作类型'}」，这里为只读查看；要编辑 / 流转请切换到该工作类型。`}
        />
      )}
      {detail && (
        <Descriptions
          column={2}
          size="small"
          bordered
          items={[
            { key: 'title', label: '标题', span: 2, children: detail.title },
            {
              key: 'owner',
              label: '归属',
              span: 2,
              children: (
                <Space size={4} wrap>
                  <Typography.Text>{detail.systemName ?? '—'}</Typography.Text>
                  <Typography.Text type="secondary">/</Typography.Text>
                  <Typography.Text>{detail.projectName ?? '—'}</Typography.Text>
                  <Typography.Text type="secondary">/</Typography.Text>
                  <Tag>{WORK_TYPE_LABEL[detail.workType ?? ''] ?? detail.workType ?? '—'}</Tag>
                </Space>
              ),
            },
            {
              key: 'status',
              label: '状态',
              children: <Tag color={DEFECT_STATUS[detail.status ?? ''] ?? 'default'}>{statusLabel(detail.status) ?? '—'}</Tag>,
            },
            { key: 'category', label: '缺陷类型', children: detail.category || '—' },
            { key: 'source', label: '缺陷来源', children: detail.source || '—' },
            { key: 'module', label: '所属模块', children: detail.module || '—' },
            {
              key: 'severity',
              label: '严重程度',
              children: detail.severity ? (
                <Tag color={SEVERITY_COLOR[detail.severity] ?? 'default'}>{detail.severity}</Tag>
              ) : (
                '—'
              ),
            },
            { key: 'priority', label: '紧急程度', children: detail.priority ? (PRIORITY_LABEL[detail.priority] ?? detail.priority) : '—' },
            { key: 'reproChance', label: '复现概率', children: detail.reproChance || '—' },
            {
              key: 'assignee', label: '处理人',
              children: assigneeLabel ? (assigneeLabel.nickname || assigneeLabel.username) : (detail.assignee || '—'),
            },
            { key: 'reporter', label: '报告人', children: detail.reporter || '—' },
            { key: 'version', label: '发现版本', children: detail.version || '—' },
            { key: 'fixVersion', label: '修复版本', children: detail.fixVersion || '—' },
            { key: 'environment', label: '环境', children: detail.environment || '—' },
            { key: 'dueDate', label: '截止日期', children: detail.dueDate || '—' },
            {
              key: 'tags', label: '标签',
              children: (detail.tags ?? '')
                ? (detail.tags as string).split(',').map((item) => item.trim()).filter(Boolean)
                    .map((item) => <Tag key={item}>{item}</Tag>)
                : '—',
            },
            { key: 'createTime', label: '创建时间', children: detail.createTime ?? '—' },
            { key: 'updateTime', label: '更新时间', children: detail.updateTime ?? '—' },
          ]}
        />
      )}

      {/* 内容区：五段长文本（Markdown）按“复现 / 描述 / 处理”分组成卡片，不再挤在概况里 */}
      {detail && (
        <Space orientation="vertical" size={12} style={{ display: 'flex', marginTop: 12 }}>
          <Card size="small" title="复现信息">
            <Descriptions column={1} size="small" items={[
              { key: 'steps', label: '复现步骤', children: paragraph(detail.steps) },
              { key: 'expected', label: '期望结果', children: paragraph(detail.expected) },
              { key: 'actual', label: '实际结果', children: paragraph(detail.actual) },
            ]} />
          </Card>
          <Card size="small" title="描述与处理">
            <Descriptions column={1} size="small" items={[
              { key: 'description', label: '详细描述', children: paragraph(detail.description) },
              { key: 'resolution', label: '解决方案', children: paragraph(detail.resolution) },
            ]} />
          </Card>
        </Space>
      )}

      {detail && (
        <Card
          size="small"
          title="关联对象"
          style={{ marginTop: 16 }}
          extra={editable && <Button size="small" onClick={() => setLinkOpen(true)}>关联测试记录 / 用例</Button>}
        >
          {(detail.links ?? []).length === 0 ? (
            <Typography.Text type="secondary">还没有关联对象</Typography.Text>
          ) : (
            <Space orientation="vertical" size={6} style={{ display: 'flex' }}>
              {(detail.links ?? []).map((link) => (
                <Space key={link.id} size={8}>
                  <Tag>{linkLabel(link.refType)}</Tag>
                  <Typography.Link onClick={() => navigate(linkPath(link.refType, link.refId))}>#{link.refId}</Typography.Link>
                  {editable && (
                    <Button size="small" type="text" danger onClick={() => void removeLink(link.id)}>取消关联</Button>
                  )}
                </Space>
              ))}
            </Space>
          )}
        </Card>
      )}

      {detail && (
        <Card
          size="small"
          title="附件"
          style={{ marginTop: 16 }}
          extra={editable && (
            <Upload showUploadList={false}
              beforeUpload={(file) => { void uploadAttachment(file as File); return false }}>
              <Button size="small" loading={uploading} icon={<UploadOutlined />}>上传附件</Button>
            </Upload>
          )}
        >
          {attachments.length === 0 ? (
            <Typography.Text type="secondary">还没有附件（日志 / 录屏 / 抓包等**任意格式**）</Typography.Text>
          ) : (
            <Space orientation="vertical" size={6} style={{ display: 'flex' }}>
              {attachments.map((file) => (
                <Space key={file.id} size={8}>
                  <Typography.Link href={file.url} target="_blank">{file.filename || '附件'}</Typography.Link>
                  <Typography.Text type="secondary" style={{ fontSize: 12 }}>{formatSize(file.size)}</Typography.Text>
                  {editable && (
                    <Button size="small" type="text" danger onClick={() => void removeAttachment(file.id)}>删除</Button>
                  )}
                </Space>
              ))}
            </Space>
          )}
        </Card>
      )}

      <Modal
        title="关联测试记录 / 用例"
        open={linkOpen}
        onCancel={() => setLinkOpen(false)}
        onOk={() => linkForm.submit()}
        destroyOnHidden
      >
        <Form form={linkForm} layout="vertical" onFinish={addLink}>
          <Form.Item name="refType" label="类型" initialValue="PERF_EXECUTION">
            <Select options={[{ value: 'PERF_EXECUTION', label: '测试记录（压测执行）' }, { value: 'CASE', label: '测试用例' }]} />
          </Form.Item>
          <Form.Item name="refId" label="对象 ID" rules={[{ required: true, message: '请输入对象 ID' }]}>
            <Input type="number" placeholder="如 12" />
          </Form.Item>
        </Form>
      </Modal>

      <Modal
        title="编辑缺陷"
        open={editing}
        width={760}
        onCancel={() => setEditing(false)}
        confirmLoading={saving}
        onOk={() => form.submit()}
        destroyOnHidden
      >
        <Form form={form} layout="vertical" onFinish={save}>
          <Tabs size="small" items={[
            { key: 'base', label: '概况', children: (<>
              <Form.Item name="title" label="缺陷标题" rules={[{ required: true, message: '请输入缺陷标题' }]}>
                <Input id="title" />
              </Form.Item>
              <Row gutter={12}>
                <Col span={8}><Form.Item name="category" label="缺陷类型"><Select id="category" options={categoryOptions} /></Form.Item></Col>
                <Col span={8}><Form.Item name="module" label="所属模块"><Input id="module" /></Form.Item></Col>
                <Col span={8}><Form.Item name="source" label="缺陷来源"><Select id="source" allowClear options={sourceOptions} /></Form.Item></Col>
              </Row>
              <Row gutter={12}>
                <Col span={8}><Form.Item name="severity" label="严重程度"><Select id="severity" options={severityOptions} /></Form.Item></Col>
                <Col span={8}><Form.Item name="priority" label="紧急程度"><Select id="priority" options={priorityOptions} /></Form.Item></Col>
                <Col span={8}><Form.Item name="reproChance" label="复现概率"><Select id="reproChance" allowClear options={reproOptions} /></Form.Item></Col>
              </Row>
            </>) },
            { key: 'repro', label: '复现', children: (<>
              <Form.Item name="steps" label="复现步骤" getValueFromEvent={(value: string) => value}><MarkdownEditor /></Form.Item>
              <Row gutter={12}>
                <Col span={12}><Form.Item name="expected" label="期望结果" getValueFromEvent={(value: string) => value}><MarkdownEditor /></Form.Item></Col>
                <Col span={12}><Form.Item name="actual" label="实际结果" getValueFromEvent={(value: string) => value}><MarkdownEditor /></Form.Item></Col>
              </Row>
            </>) },
            { key: 'handle', label: '处理', children: (<>
              <Row gutter={12}>
                <Col span={8}>
                  <Form.Item name="assigneeId" label="处理人">
                    <Select id="assigneeId" allowClear placeholder="从项目成员里选"
                      options={members.map((m) => ({ value: m.userId, label: m.nickname || m.username }))} />
                  </Form.Item>
                </Col>
                <Col span={8}><Form.Item name="version" label="发现版本"><Input id="version" /></Form.Item></Col>
                <Col span={8}><Form.Item name="fixVersion" label="修复版本"><Input id="fixVersion" /></Form.Item></Col>
              </Row>
              <Row gutter={12}>
                <Col span={8}><Form.Item name="environment" label="环境"><AutoComplete id="environment" options={environmentOptions.map((option) => ({ value: option.value }))} /></Form.Item></Col>
                <Col span={8}><Form.Item name="dueDate" label="截止日期"><DatePicker id="dueDate" style={{ width: '100%' }} /></Form.Item></Col>
                <Col span={8}><Form.Item name="tags" label="标签"><Input id="tags" placeholder="逗号分隔" /></Form.Item></Col>
              </Row>
              <Form.Item name="description" label="详细描述" getValueFromEvent={(value: string) => value}><MarkdownEditor /></Form.Item>
              <Form.Item name="resolution" label="解决方案" getValueFromEvent={(value: string) => value}><MarkdownEditor /></Form.Item>
            </>) },
          ]} />
        </Form>
      </Modal>

      {/* 缺陷流转流程图（静态）：主流程线性铺开、高亮当前状态；REOPENED 单独提示 */}
      <Modal
        title="缺陷流转"
        open={flowOpen}
        footer={null}
        onCancel={() => setFlowOpen(false)}
        width={720}
        destroyOnHidden
      >
        {detail && (() => {
          const status = detail.status ?? ''
          const reopened = status === 'REOPENED'
          // REOPENED 回到「已指派」这一步；其余按主流程定位；未知状态落回起点
          const index = DEFECT_FLOW.indexOf((reopened ? 'ASSIGNED' : status) as (typeof DEFECT_FLOW)[number])
          return (
            <Space orientation="vertical" size={16} style={{ display: 'flex' }}>
              <Steps
                size="small"
                current={index < 0 ? 0 : index}
                items={DEFECT_FLOW.map((step) => ({ title: statusLabel(step) ?? step }))}
              />
              {reopened && (
                <Alert
                  type="warning"
                  showIcon
                  message="当前为「已重开」：流程回到「已指派」，等待重新指派处理。"
                />
              )}
              <Typography.Text type="secondary">
                当前状态：
                <Tag color={DEFECT_STATUS[status] ?? 'default'}>{statusLabel(status) ?? (status || '—')}</Tag>
              </Typography.Text>
            </Space>
          )
        })()}
      </Modal>
    </Card>
  )
}

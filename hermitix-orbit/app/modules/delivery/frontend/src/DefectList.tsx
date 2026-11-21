import { useCallback, useEffect, useState } from 'react'
import {
  AutoComplete, Button, Card, Col, DatePicker, Dropdown, Form, Input, Modal, Popconfirm, Row, Segmented, Select, Space, Switch, Tabs, Tag,
  Typography, message,
} from 'antd'
import dayjs from 'dayjs'
import { DataTable, MarkdownEditor, OptionDictEditor, useOptions, PageTitle, showError } from '@hermitix-orbit/plugin-ui'
import type { DataTableColumn } from '@hermitix-orbit/plugin-ui'
import type { PageData, PluginPageProps } from '@hermitix-orbit/plugin-ui'
import DefectStatsBar from './DefectStatsBar'
import type { DefectStats } from './DefectStatsBar'

/**
 * 缺陷列表。
 *
 * <p>在本页即可**新建 / 编辑 / 流转 / 删除**，不必点进详情页（详情页仍保留，看历史与完整信息）。
 * 各下拉都可在**基础配置**里自定义：严重程度 `defect.severity.options`、紧急程度 `defect.priority.options`、
 * 缺陷类型 `defect.category.options`、缺陷来源 `defect.source.options`、复现概率 `defect.repro.options`
 * （形如 `致命,严重,一般` 或 `HIGH:高,MEDIUM:中`）。</p>
 */
export interface Defect {
  id: number
  title: string
  description?: string
  module?: string
  severity?: string
  priority?: string
  status?: string
  assignee?: string
  reporter?: string
  environment?: string
  version?: string
  /** 分类 / 处理人（成员 id）/ 解决方案 */
  category?: string
  assigneeId?: number
  resolution?: string
  /** 结构性字段：来源 / 复现概率 / 复现步骤 / 期望·实际结果 / 修复版本 / 截止日期 / 标签 */
  source?: string
  reproChance?: string
  steps?: string
  expected?: string
  actual?: string
  fixVersion?: string
  dueDate?: string
  tags?: string
  /** 关联对象（详情接口返回）：测试记录 / 用例 */
  links?: { id: number; refType: string; refId: number }[]
  /** 所属工作类型 / 项目 / 系统 */
  workType?: string
  projectName?: string
  systemName?: string
  /** 所属项目迭代（需求 29-7）：归入后带出迭代名 */
  iterationId?: number
  iterationName?: string
  createTime?: string
  updateTime?: string
}

import { DEFECT_STATUS, DEFAULT_DEFECT_STATUSES, DEFAULT_DEFECT_ENVIRONMENTS, SEVERITY_COLOR, WORK_TYPE_LABEL, DEFAULT_SEVERITY, DEFAULT_PRIORITY, PRIORITY_LABEL, DEFAULT_CATEGORIES, DEFAULT_SOURCES, DEFAULT_REPROS } from './defectConstants'
const REPRO_COLOR: Record<string, string> = {
  必现: 'red', 大概率: 'volcano', 小概率: 'orange', 偶现: 'gold', 无法复现: 'default',
}

/** 解析配置里的可选项：`A,B` 或 `A:甲,B:乙` → `{value,label}[]` */
export function parseOptions(raw: string | undefined, fallback: string[], labelMap?: Record<string, string>) {
  const text = (raw ?? '').trim()
  const codes = text ? text.split(',').map((x) => x.trim()).filter(Boolean) : fallback
  return codes.map((item) => {
    const [value, label] = item.split(':').map((x) => x.trim())
    return { value, label: label || labelMap?.[value] || value }
  })
}

export default function DefectList({ http, hasPermission, navigate, user, workType, isAdmin }: PluginPageProps) {
  const [rows, setRows] = useState<Defect[]>([])
  const [total, setTotal] = useState(0)
  const [pageNum, setPageNum] = useState(1)
  const [pageSize, setPageSize] = useState(20)
  const [keyword, setKeyword] = useState('')
  const [loading, setLoading] = useState(false)
  const [open, setOpen] = useState(false)
  const [editing, setEditing] = useState<Defect | null>(null)
  const [saving, setSaving] = useState(false)
  const [severityOptions, setSeverityOptions] = useState(parseOptions(undefined, DEFAULT_SEVERITY))
  const [priorityOptions, setPriorityOptions] = useState(parseOptions(undefined, DEFAULT_PRIORITY, PRIORITY_LABEL))
  const [sourceOptions, setSourceOptions] = useState(parseOptions(undefined, DEFAULT_SOURCES))
  const [reproOptions, setReproOptions] = useState(parseOptions(undefined, DEFAULT_REPROS))
  /** 缺陷类型选项（基础配置 `defect.category.options`，可编辑） */
  const [categoryOptions, setCategoryOptions] = useState(parseOptions(undefined, DEFAULT_CATEGORIES))
  /** 范围：当前类型（= 当前工作类型）/ 当前项目（后者需 `defect:view:project`） */
  const [scope, setScope] = useState<'type' | 'project'>('type')
  /** 每行的可用流转（点开下拉时才取） */
  const [transitions, setTransitions] = useState<Record<number, { targetStatus: string; label: string }[]>>({})
  /** 缺陷类型筛选 */
  const [category, setCategory] = useState<string | undefined>(undefined)
  /** 缺陷来源筛选 */
  const [sourceFilter, setSourceFilter] = useState<string | undefined>(undefined)
  /** 迭代筛选（需求 29-7）与批量归属 */
  const [iterations, setIterations] = useState<{ id: number; name: string }[]>([])
  const [iterationFilter, setIterationFilter] = useState<number | undefined>(undefined)
  const [selectedIds, setSelectedIds] = useState<number[]>([])
  // S-196①：工作空间缺陷统计（总数 / byStatus / bySeverity）——直连接口，无二次加工
  const [stats, setStats] = useState<DefectStats | null>(null)
  const [iterationAssignOpen, setIterationAssignOpen] = useState(false)
  const [iterationAssignValue, setIterationAssignValue] = useState<number | undefined>(undefined)
  /** 项目成员（处理人下拉；来自 `/members`，与看板指派同一份） */
  const [members, setMembers] = useState<{ userId: number; username: string; nickname?: string }[]>([])
  const [form] = Form.useForm()
  /** 外部缺陷同步配置弹窗（H-7，管理员 / `defect:manage`） */
  const [externalOpen, setExternalOpen] = useState(false)

  const canManage = hasPermission('defect:manage')
  // 状态显示名 / 环境候选：平台字典可自定义（`defect.status.options` / `defect.environment.options`）
  const { options: statusOptions, reload: reloadStatuses } = useOptions(http, 'defect.status.options', DEFAULT_DEFECT_STATUSES)
  const { options: environmentOptions, reload: reloadEnvironments } = useOptions(http, 'defect.environment.options', DEFAULT_DEFECT_ENVIRONMENTS)
  const statusLabel = (value?: string) => statusOptions.find((option) => option.value === value)?.label ?? value
  /** 能看「整个项目」的缺陷吗（跨工作类型汇总视图） */
  const canViewProject = hasPermission('defect:view:project')

  // 严重程度 / 紧急程度选项：管理员可在基础配置里自定义；缺陷类型改为**按工作类型的字典**
  //（`GET /api/v1/defect-categories?workType=当前`，首次读取自动种默认；取不到退回基础配置/内置默认）
  useEffect(() => {
    http
      .get<Record<string, string>>('/api/v1/system/config')
      .then((config) => {
        setSeverityOptions(parseOptions(config['defect.severity.options'], DEFAULT_SEVERITY))
        setPriorityOptions(parseOptions(config['defect.priority.options'], DEFAULT_PRIORITY, PRIORITY_LABEL))
        setSourceOptions(parseOptions(config['defect.source.options'], DEFAULT_SOURCES))
        setReproOptions(parseOptions(config['defect.repro.options'], DEFAULT_REPROS))
      })
      .catch(() => undefined)
    http
      .get<{ id: number; name: string; color?: string; enabled: number }[]>('/api/v1/defect-categories',
        { workType: workType ?? 'functional' })
      .then((items) => {
        const usable = (items ?? []).filter((item) => item.enabled !== 0)
        if (usable.length > 0) {
          setCategoryOptions(usable.map((item) => ({ value: item.name, label: item.name })))
        }
      })
      .catch(() => undefined)
  }, [http, workType])

  // 项目成员（处理人下拉用）
  useEffect(() => {
    http
      .get<{ userId: number; username: string; nickname?: string }[]>('/api/v1/members')
      .then((data) => setMembers(data ?? []))
      .catch(() => setMembers([]))
  }, [http])

  // 迭代列表（项目级，来自内核）：给「迭代」筛选与批量归属用
  useEffect(() => {
    http.get<{ id: number; name: string }[]>('/api/v1/iterations')
      .then((data) => setIterations(data ?? []))
      .catch(() => setIterations([]))
  }, [http])

  const load = useCallback(async () => {
    setLoading(true)
    try {
      // 范围：默认当前类型（= 当前工作类型）；有权限时可切到「当前项目」（跨工作类型汇总）
      const data = await http.get<PageData<Defect>>(
        scope === 'project' ? '/api/v1/project-defects' : '/api/v1/defects',
        {
          pageNum,
          pageSize,
          keyword: keyword || undefined,
          category: category || undefined,
          source: sourceFilter || undefined,
          iterationId: iterationFilter ?? undefined,
        })
      setRows(data.list ?? [])
      setTotal(data.total ?? 0)
    } finally {
      setLoading(false)
    }
  }, [http, pageNum, pageSize, keyword, category, sourceFilter, scope, iterationFilter])

  // S-196①：摘要随列表同刷新点（删 / 流转 / 过滤后同步）。统计只认工作空间（接口口径）。
  const loadStats = useCallback(async () => {
    try {
      setStats(await http.get<DefectStats>('/api/v1/defects/statistics'))
    } catch {
      setStats(null)
    }
  }, [http])
  useEffect(() => { void loadStats() }, [loadStats, rows])


  useEffect(() => {
    void load()
  }, [load])

  function openCreate() {
    form.resetFields()
    form.setFieldsValue({
      severity: severityOptions[0]?.value,
      priority: priorityOptions[1]?.value ?? priorityOptions[0]?.value,
      category: categoryOptions[0]?.value,
      source: sourceOptions[0]?.value,
      reproChance: reproOptions[0]?.value,
    })
    setEditing(null)
    setOpen(true)
  }

  /** 详情页路径：项目范围下带 `?scope=project`，详情页据此对跨工作类型的缺陷走项目接口（只读） */
  const detailPath = (id: number) => (scope === 'project' ? `/defects/${id}?scope=project` : `/defects/${id}`)

  function openEdit(row: Defect) {
    form.resetFields()
    form.setFieldsValue({
      title: row.title,
      category: row.category,
      module: row.module,
      source: row.source,
      severity: row.severity,
      priority: row.priority,
      reproChance: row.reproChance,
      assigneeId: row.assigneeId,
      version: row.version,
      fixVersion: row.fixVersion,
      environment: row.environment,
      dueDate: row.dueDate ? dayjs(row.dueDate) : undefined,
      tags: row.tags,
      steps: row.steps,
      expected: row.expected,
      actual: row.actual,
      resolution: row.resolution,
      description: row.description,
    })
    setEditing(row)
    setOpen(true)
  }

  async function submit(values: Record<string, unknown>) {
    setSaving(true)
    // 截止日期用 DatePicker（dayjs）——落库前转成日期字符串
    const payload = { ...values, dueDate: values.dueDate ? dayjs(values.dueDate as never).format('YYYY-MM-DD') : null }
    try {
      if (editing) {
        await http.put(`/api/v1/defects/${editing.id}`, payload)
        message.success('缺陷已更新')
      } else {
        await http.post('/api/v1/defects', payload)
        message.success('缺陷已创建')
      }
      setOpen(false)
      setEditing(null)
      await load()
    } catch (cause) {
      showError(cause)
    } finally {
      setSaving(false)
    }
  }

  async function remove(row: Defect) {
    try {
      await http.del(`/api/v1/defects/${row.id}`)
      message.success('缺陷已删除')
      await load()
    } catch (cause) {
      showError(cause)
    }
  }

  /** 取该缺陷当前可用的流转（服务端状态机是唯一一份） */
  async function loadTransitions(row: Defect) {
    if (transitions[row.id]) {
      return
    }
    try {
      const items = await http.get<{ targetStatus: string; label: string }[]>(`/api/v1/defects/${row.id}/transitions`)
      setTransitions((prev) => ({ ...prev, [row.id]: items ?? [] }))
    } catch (cause) {
      showError(cause)
    }
  }

  async function doTransition(row: Defect, targetStatus: string) {
    try {
      await http.post(`/api/v1/defects/${row.id}/transition`, { targetStatus })
      message.success('状态已流转')
      // 状态变了，流转列表要重新取
      setTransitions((prev) => {
        const next = { ...prev }
        delete next[row.id]
        return next
      })
      await load()
    } catch (cause) {
      showError(cause)
    }
  }

  const [pendingDelete, setPendingDelete] = useState<Defect | null>(null)
  const columns: DataTableColumn<Defect>[] = [
    {
      title: '缺陷标题',
      dataIndex: 'title', sortable: true, width: 220, fixed: 'left', ellipsis: true,
      render: (title: string, row) => (
        <Space orientation="vertical" size={0}>
          <Typography.Link onClick={() => navigate(detailPath(row.id))}>{title}</Typography.Link>
          {row.module ? (
            <Typography.Text type="secondary" style={{ fontSize: 12 }}>
              {row.module}
            </Typography.Text>
          ) : null}
        </Space>
      ),
    },
    {
      title: '所属项目',
      key: 'project',
      width: 180,
      render: (_, row) =>
        row.projectName ? (
          <Space orientation="vertical" size={0}>
            <Typography.Text>{row.projectName}</Typography.Text>
            {row.systemName ? (
              <Typography.Text type="secondary" style={{ fontSize: 12 }}>
                {row.systemName}
              </Typography.Text>
            ) : null}
          </Space>
        ) : (
          '—'
        ),
    },
    {
      title: '工作类型',
      dataIndex: 'workType', sortable: true,
      width: 110,
      render: (value?: string) => (value ? <Tag>{WORK_TYPE_LABEL[value] ?? value}</Tag> : '—'),
    },
    { title: '缺陷类型', dataIndex: 'category', sortable: true, width: 110, render: (value?: string) => value || '—' },
    { title: '来源', dataIndex: 'source', sortable: true, width: 110, render: (value?: string) => value || '—' },
    { title: '描述', dataIndex: 'description', ellipsis: true, minWidth: 200 },
    {
      title: '严重程度',
      dataIndex: 'severity', sortable: true,
      width: 110,
      render: (severity?: string) =>
        severity ? <Tag color={SEVERITY_COLOR[severity] ?? 'default'}>{severity}</Tag> : '—',
    },
    {
      title: '紧急程度',
      dataIndex: 'priority', sortable: true,
      width: 100,
      render: (priority?: string) => (priority ? (PRIORITY_LABEL[priority] ?? priority) : '—'),
    },
    {
      title: '复现概率',
      dataIndex: 'reproChance', sortable: true,
      width: 100,
      render: (value?: string) => (value ? <Tag color={REPRO_COLOR[value] ?? 'default'}>{value}</Tag> : '—'),
    },
    {
      title: '状态',
      dataIndex: 'status', sortable: true,
      width: 120,
      render: (status?: string) => <Tag color={DEFECT_STATUS[status ?? ''] ?? 'default'}>{statusLabel(status) ?? '—'}</Tag>,
    },
    {
      title: '处理人', key: 'assignee', sortable: true, width: 120,
      render: (_, row) => {
        const member = members.find((item) => item.userId === row.assigneeId)
        return member ? (member.nickname || member.username) : (row.assignee || '—')
      },
    },
    { title: '迭代', dataIndex: 'iterationName', sortable: true, width: 130, ellipsis: true, render: (value?: string) => value || '—' },
    { title: '创建时间', dataIndex: 'createTime', sortable: true, width: 180, render: (value?: string) => value ?? '—' },
    {
      title: '操作',
      key: 'actions',
      width: 130,
      fixed: 'right',
      render: (_, row) => (
        <Space size={4}>
          <Button type="link" onClick={() => navigate(detailPath(row.id))}>详情</Button>
          {canManage && scope === 'type' && (
            <Dropdown
              trigger={['click']}
              onOpenChange={(isOpen) => {
                if (isOpen) {
                  void loadTransitions(row)
                }
              }}
              menu={{
                items: [
                  { key: 'edit', label: '编辑' },
                  ...(transitions[row.id] ?? []).map((item) => ({
                    key: `flow:${item.targetStatus}`,
                    label: item.label,
                  })),
                  { key: 'delete', label: '删除', danger: true },
                ],
                onClick: ({ key }) => {
                  if (key === 'edit') {
                    openEdit(row)
                  } else if (key === 'delete') {
                    setPendingDelete(row)
                  } else if (String(key).startsWith('flow:')) {
                    void doTransition(row, String(key).slice(5))
                  }
                },
              }}
            >
              <Button type="link" size="small">更多</Button>
            </Dropdown>
          )}
        </Space>
      ),
    },
  ]

  /** 把勾选的缺陷归入某迭代（选「清除归属」= 0 则移出） */
  async function assignIteration() {
    if (selectedIds.length === 0) {
      return
    }
    try {
      await http.post('/api/v1/defects/iteration', {
        defectIds: selectedIds,
        iterationId: iterationAssignValue && iterationAssignValue > 0 ? iterationAssignValue : null,
      })
      message.success('已归入迭代')
      setIterationAssignOpen(false)
      setSelectedIds([])
      await load()
    } catch (cause) {
      showError(cause)
    }
  }

  return (
    <Card
      title={<PageTitle text="缺陷列表" topic="defect.list" />}
      extra={
        <Space>
          {canViewProject && (
            <Segmented
              value={scope}
              onChange={(value) => { setPageNum(1); setScope(value as 'type' | 'project') }}
              options={[{ value: 'type', label: '当前类型' }, { value: 'project', label: '当前项目' }]}
            />
          )}
          <Select
            allowClear
            placeholder="全部类型"
            style={{ width: 140 }}
            value={category}
            options={categoryOptions}
            onChange={(value) => { setPageNum(1); setCategory(value) }}
          />
          <Select
            allowClear
            placeholder="全部来源"
            style={{ width: 130 }}
            value={sourceFilter}
            options={sourceOptions}
            onChange={(value) => { setPageNum(1); setSourceFilter(value) }}
          />
          <Select
            allowClear
            placeholder="全部迭代"
            style={{ width: 150 }}
            value={iterationFilter}
            options={iterations.map((item) => ({ value: item.id, label: item.name }))}
            onChange={(value) => { setPageNum(1); setIterationFilter(value) }}
          />
          <Input.Search
            placeholder="按标题 / 描述搜索"
            allowClear
            style={{ width: 220 }}
            onSearch={(value) => {
              setPageNum(1)
              setKeyword(value.trim())
            }}
          />
          {canManage && <Button type="primary" onClick={openCreate}>新建缺陷</Button>}
          {canManage && <Button onClick={() => setExternalOpen(true)}>外部系统</Button>}
          {isAdmin && <OptionDictEditor http={http} configKey="defect.status.options" fallback={DEFAULT_DEFECT_STATUSES} label="缺陷状态显示名" onSaved={reloadStatuses} />}
          {isAdmin && <OptionDictEditor http={http} configKey="defect.environment.options" fallback={DEFAULT_DEFECT_ENVIRONMENTS} label="缺陷环境候选" onSaved={reloadEnvironments} />}
          {canManage && <Button onClick={() => navigate('/defects/categories')}>类型管理</Button>}
          {canManage && (
            <Button disabled={selectedIds.length === 0}
              onClick={() => { setIterationAssignValue(undefined); setIterationAssignOpen(true) }}>
              归入迭代{selectedIds.length > 0 ? `（${selectedIds.length}）` : ''}
            </Button>
          )}
        </Space>
      }
    >
      <DefectStatsBar stats={stats} statusLabel={statusLabel} statusColor={DEFECT_STATUS} severityColor={SEVERITY_COLOR} />
      <DataTable tableKey="defect.list" user={user}
        rowKey="id"
        columns={columns}
        dataSource={rows}
        loading={loading}
        rowSelection={canManage
          ? { selectedRowKeys: selectedIds, onChange: (keys) => setSelectedIds(keys as number[]) }
          : undefined}
        pagination={{
          current: pageNum,
          pageSize,
          total,
          showSizeChanger: true,
          showTotal: (count) => `共 ${count} 条`,
          onChange: (page, size) => {
            setPageNum(page)
            setPageSize(size)
          },
        }}
      />

      <Modal
        title={editing ? `编辑缺陷 ${editing.title}` : '新建缺陷'}
        open={open}
        width={760}
        onCancel={() => {
          setOpen(false)
          setEditing(null)
        }}
        confirmLoading={saving}
        onOk={() => form.submit()}
        destroyOnHidden
      >
        <Form form={form} layout="vertical" onFinish={submit}>
          <Tabs
            defaultActiveKey="basic"
            items={[
              {
                key: 'basic',
                label: '概况',
                forceRender: true,
                children: (
                  <>
                    <Form.Item name="title" label="缺陷标题" rules={[{ required: true, message: '请输入缺陷标题' }]}>
                      <Input id="title" placeholder="如：登录接口返回 500" />
                    </Form.Item>
                    <Row gutter={12}>
                      <Col span={8}>
                        <Form.Item name="category" label="缺陷类型" rules={[{ required: true, message: '请选择缺陷类型' }]}>
                          <Select id="category" options={categoryOptions} />
                        </Form.Item>
                      </Col>
                      <Col span={8}>
                        <Form.Item name="module" label="所属模块">
                          <Input id="module" placeholder="如：用户中心 / 登录" />
                        </Form.Item>
                      </Col>
                      <Col span={8}>
                        <Form.Item name="source" label="缺陷来源">
                          <Select id="source" allowClear options={sourceOptions} />
                        </Form.Item>
                      </Col>
                    </Row>
                    <Row gutter={12}>
                      <Col span={8}>
                        <Form.Item name="severity" label="严重程度">
                          <Select id="severity" options={severityOptions} />
                        </Form.Item>
                      </Col>
                      <Col span={8}>
                        <Form.Item name="priority" label="紧急程度">
                          <Select id="priority" options={priorityOptions} />
                        </Form.Item>
                      </Col>
                      <Col span={8}>
                        <Form.Item name="reproChance" label="复现概率">
                          <Select id="reproChance" allowClear options={reproOptions} />
                        </Form.Item>
                      </Col>
                    </Row>
                  </>
                ),
              },
              {
                key: 'repro',
                label: '复现信息',
                forceRender: true,
                children: (
                  <>
                    <Form.Item name="steps" label="复现步骤" getValueFromEvent={(value: string) => value}>
                      <MarkdownEditor compact />
                    </Form.Item>
                    <Row gutter={12}>
                      <Col span={12}>
                        <Form.Item name="expected" label="期望结果" getValueFromEvent={(value: string) => value}>
                          <MarkdownEditor compact />
                        </Form.Item>
                      </Col>
                      <Col span={12}>
                        <Form.Item name="actual" label="实际结果" getValueFromEvent={(value: string) => value}>
                          <MarkdownEditor compact />
                        </Form.Item>
                      </Col>
                    </Row>
                  </>
                ),
              },
              {
                key: 'handle',
                label: '处理信息',
                forceRender: true,
                children: (
                  <>
                    <Row gutter={12}>
                      <Col span={8}>
                        <Form.Item name="assigneeId" label="处理人">
                          <Select id="assigneeId" allowClear placeholder="从项目成员里选"
                            options={members.map((member) => ({ value: member.userId, label: member.nickname || member.username }))} />
                        </Form.Item>
                      </Col>
                      <Col span={8}>
                        <Form.Item name="version" label="发现版本">
                          <Input id="version" placeholder="如：v1.2.0" />
                        </Form.Item>
                      </Col>
                      <Col span={8}>
                        <Form.Item name="fixVersion" label="修复版本">
                          <Input id="fixVersion" placeholder="如：v1.2.1" />
                        </Form.Item>
                      </Col>
                    </Row>
                    <Row gutter={12}>
                      <Col span={8}>
                        <Form.Item name="environment" label="环境">
                          <AutoComplete id="environment" placeholder="如：生产 / 预发 / Chrome 120"
                            options={environmentOptions.map((option) => ({ value: option.value }))} />
                        </Form.Item>
                      </Col>
                      <Col span={8}>
                        <Form.Item name="dueDate" label="截止日期">
                          <DatePicker id="dueDate" style={{ width: '100%' }} placeholder="可选" />
                        </Form.Item>
                      </Col>
                      <Col span={8}>
                        <Form.Item name="tags" label="标签">
                          <Input id="tags" placeholder="逗号分隔，如 回归,阻塞" />
                        </Form.Item>
                      </Col>
                    </Row>
                  </>
                ),
              },
              {
                key: 'detail',
                label: '详细描述',
                forceRender: true,
                children: (
                  <Form.Item name="description" label="详细描述" getValueFromEvent={(value: string) => value}>
                    <MarkdownEditor compact />
                  </Form.Item>
                ),
              },
              ...(editing ? [{
                key: 'resolution',
                label: '解决方案',
                forceRender: true,
                children: (
                  <Form.Item name="resolution" label="解决方案" getValueFromEvent={(value: string) => value}>
                    <MarkdownEditor compact />
                  </Form.Item>
                ),
              }] : []),
            ]}
          />
        </Form>
      </Modal>

      {/* 单条删除确认（从行内「更多」进来也要先确认） */}
      <Modal
        open={Boolean(pendingDelete)}
        title="删除缺陷"
        onCancel={() => setPendingDelete(null)}
        onOk={() => {
          const row = pendingDelete
          setPendingDelete(null)
          if (row) {
            void remove(row)
          }
        }}
        okText="删除"
        okButtonProps={{ danger: true }}
        cancelText="取消"
        destroyOnHidden
      >
        <Space orientation="vertical" size={4} style={{ display: 'flex' }}>
          <Typography.Text>{pendingDelete?.title ?? ''}</Typography.Text>
          <Typography.Text type="secondary" style={{ fontSize: 12 }}>
            删除后不可恢复（软删）。确定删除该缺陷？
          </Typography.Text>
        </Space>
      </Modal>

      {/* 归入迭代（需求 29-7）：把勾选的缺陷归入某项目迭代（或清除归属） */}
      <Modal
        title={`归入迭代（已选 ${selectedIds.length} 条）`}
        open={iterationAssignOpen}
        onCancel={() => setIterationAssignOpen(false)}
        onOk={() => void assignIteration()}
        okText="确定"
        cancelText="取消"
        destroyOnHidden
      >
        <Space orientation="vertical" size={8} style={{ display: 'flex' }}>
          <Typography.Text type="secondary" style={{ fontSize: 12 }}>
            选一个迭代归入；选「（清除归属）」则把它们移出当前迭代。
          </Typography.Text>
          <Select
            style={{ width: '100%' }} placeholder="选择迭代" value={iterationAssignValue}
            onChange={(value: number) => setIterationAssignValue(value)}
            options={[{ value: 0, label: '（清除归属）' },
              ...iterations.map((item) => ({ value: item.id, label: item.name }))]}
          />
        </Space>
      </Modal>

      <ExternalConfigModal http={http} open={externalOpen} onClose={() => setExternalOpen(false)} />
    </Card>
  )
}

/** 外部缺陷同步配置弹窗（H-7）：GitHub Issues 连接配置。`token` **掩码**、留空 = 不修改（密钥不回显）。 */
function ExternalConfigModal({ http, open, onClose }: {
  http: PluginPageProps['http']; open: boolean; onClose: () => void
}) {
  const [form] = Form.useForm()
  const [loading, setLoading] = useState(false)
  const [saving, setSaving] = useState(false)

  useEffect(() => {
    if (!open) {
      return
    }
    setLoading(true)
    http.get<Record<string, unknown>>('/api/v1/defect-external-config')
      .then((config) => form.setFieldsValue({ ...config, token: '' }))   // 密钥不回显：留空 = 不修改
      .catch(() => undefined)
      .finally(() => setLoading(false))
  }, [open, http, form])

  async function save() {
    const values = await form.validateFields()
    setSaving(true)
    try {
      await http.put('/api/v1/defect-external-config', values)
      message.success('已保存')
      onClose()
    } catch (cause) {
      showError(cause)
    } finally {
      setSaving(false)
    }
  }

  return (
    <Modal title="外部缺陷同步" open={open} onCancel={onClose} onOk={() => void save()}
      confirmLoading={saving} width={560} destroyOnHidden>
      <Form form={form} layout="vertical" disabled={loading}>
        <Form.Item name="enabled" label="启用" valuePropName="checked">
          <Switch />
        </Form.Item>
        <Form.Item name="system" label="外部系统" initialValue="GITHUB">
          <Select options={[{ value: 'GITHUB', label: 'GitHub Issues' }, { value: 'JIRA', label: 'Jira' },
            { value: 'YOUTRACK', label: 'YouTrack' }]} />
        </Form.Item>
        <Form.Item name="apiBase" label="API 基址"
          extra="GitHub 默认 https://api.github.com；Jira / YouTrack 填你自己的站点">
          <Input placeholder="https://api.github.com" />
        </Form.Item>
        <Form.Item name="repo" label="目标"
          rules={[{ required: true, message: 'GitHub 填 owner/name；Jira 填项目 key；YouTrack 填项目 shortName' }]}>
          <Input placeholder="owner/repo 或 PROJ" />
        </Form.Item>
        <Form.Item name="token" label="令牌"
          extra="GitHub 填 PAT；Jira 填 邮箱:API令牌；YouTrack 填永久令牌。留空 = 不修改（密钥不回显）">
          <Input.Password placeholder="ghp_… 或 you@x.com:ATATT…" autoComplete="new-password" />
        </Form.Item>
      </Form>
    </Modal>
  )
}

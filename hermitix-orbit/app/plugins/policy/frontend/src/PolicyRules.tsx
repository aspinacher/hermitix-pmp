import { useCallback, useEffect, useMemo, useState } from 'react'
import {
  Alert, AutoComplete, Button, Form, Input, InputNumber, Modal, Popconfirm, Radio, Select, Space, Switch,
  Tag, Typography, message,
} from 'antd'
import { PlusOutlined, QuestionCircleOutlined } from '@ant-design/icons'
import { DataTable, showError } from '@hermitix-orbit/plugin-ui'
import type { PluginPageProps } from '@hermitix-orbit/plugin-ui'
import {
  PREDICATES, PREDICATE_LABEL, RULE_TYPES, RULE_TYPE_COLOR, RULE_TYPE_LABEL, STRICTNESS,
  STRICTNESS_COLOR, STRICTNESS_LABEL, TARGET_SUGGESTIONS, predicateMeta, type ParamField,
} from './policyMeta'

/** 规范档（与 PolicyList 的列表接口同形；此处只取要用的字段）。 */
export interface ProfileOption {
  id: number; scope: string; name: string; work_type?: string | null
}

/** 一条规则（后端 `kernel.policyRule.list` 原样返回，snake_case）。 */
interface Rule {
  id: number; profile_id: number; code: string; type: string; target: string
  predicate: string; params?: string | null; strictness: string
  message?: string | null; doc_url?: string | null; enabled: number
}

interface Props extends Pick<PluginPageProps, 'http' | 'hasPermission'> {
  profiles: ProfileOption[]
  profileId?: number
  onProfileIdChange: (id: number) => void
}

/** 用户看参数用的紧凑展示：`{ field: "steps" }`。 */
function paramsPreview(raw?: string | null): string {
  if (!raw) return '—'
  try {
    const parsed = JSON.parse(raw)
    if (parsed && typeof parsed === 'object') {
      return Object.entries(parsed)
        .map(([k, v]) => `${k}: ${Array.isArray(v) ? `[${v.join(', ')}]` : JSON.stringify(v)}`)
        .join(', ')
    }
  } catch {
    return raw
  }
  return raw
}

/**
 * 规则 Tab：选规范档 → 管它的规则（新建 / 编辑 / 删除）。
 *
 * <p>这正是 S-196 补的缺口——规范档的 PUT **不写规则**，此前既无接口调用也无 UI，
 * 规则根本建不出来（策略功能实际是死的）。编辑语义按后端 {@code PolicyEngine} 定：
 * `params` 按所选谓词**动态渲染**（形状见 {@link PREDICATES}），落库序列化为 JSON 字符串。</p>
 */
export default function PolicyRules({ http, hasPermission, profiles, profileId, onProfileIdChange }: Props) {
  const canManage = hasPermission('policy:manage')
  const [rules, setRules] = useState<Rule[]>([])
  const [total, setTotal] = useState(0)
  const [pageNum, setPageNum] = useState(1)
  const [pageSize, setPageSize] = useState(20)
  const [keyword, setKeyword] = useState('')
  const [loading, setLoading] = useState(false)
  const [formOpen, setFormOpen] = useState(false)
  const [editing, setEditing] = useState<Rule | null>(null)
  const [form] = Form.useForm()
  const predicate = Form.useWatch('predicate', form) as string | undefined

  const load = useCallback(async () => {
    if (!profileId) { setRules([]); setTotal(0); return }
    setLoading(true)
    try {
      const page = await http.get<{ list: Rule[]; total: number }>(
        `/api/v1/policies/${profileId}/rules`, { pageNum, pageSize, keyword })
      setRules(page.list ?? [])
      setTotal(page.total ?? 0)
    } catch (cause) {
      showError(cause)
    } finally {
      setLoading(false)
    }
  }, [http, profileId, pageNum, pageSize, keyword])

  useEffect(() => { void load() }, [load])

  const currentProfile = useMemo(
    () => profiles.find((p) => p.id === profileId), [profiles, profileId])

  const openCreate = () => {
    setEditing(null)
    form.resetFields()
    form.setFieldsValue({ type: 'MANDATORY', strictness: 'WARN', predicate: 'requiredField', enabled: true })
    setFormOpen(true)
  }

  const openEdit = (rule: Rule) => {
    setEditing(rule)
    let params: Record<string, unknown> = {}
    if (rule.params) {
      try { params = JSON.parse(rule.params) ?? {} } catch { params = {} }
    }
    form.setFieldsValue({
      code: rule.code, type: rule.type, target: rule.target, predicate: rule.predicate,
      strictness: rule.strictness, message: rule.message, doc_url: rule.doc_url,
      enabled: rule.enabled === 1, params,
    })
    setFormOpen(true)
  }

  const submit = async () => {
    try {
      const values = await form.validateFields()
      const meta = predicateMeta(values.predicate)
      const paramsObj: Record<string, unknown> = {}
      const raw = (values.params ?? {}) as Record<string, unknown>
      for (const field of meta?.params ?? []) {
        const value = raw[field.name]
        if (value === undefined || value === null || value === ''
          || (Array.isArray(value) && value.length === 0)) continue
        paramsObj[field.name] = value
      }
      const payload = {
        code: String(values.code).trim(),
        type: values.type,
        target: String(values.target).trim(),
        predicate: values.predicate,
        params: Object.keys(paramsObj).length ? JSON.stringify(paramsObj) : null,
        strictness: values.strictness,
        message: values.message ?? null,
        doc_url: values.doc_url ?? null,
        enabled: values.enabled ? 1 : 0,
      }
      if (editing) {
        await http.put(`/api/v1/policies/${profileId}/rules/${editing.id}`, payload)
      } else {
        await http.post(`/api/v1/policies/${profileId}/rules`, payload)
      }
      message.success(editing ? '已更新' : '已新建')
      setFormOpen(false)
      void load()
    } catch (cause) {
      showError(cause)
    }
  }

  const remove = (rule: Rule) => {
    void http.del(`/api/v1/policies/${profileId}/rules/${rule.id}`)
      .then(() => { message.success('已删除'); void load() })
      .catch(showError)
  }

  const columns = [
    { title: '规则码', dataIndex: 'code', key: 'code', width: 240,
      render: (code: string) => <Typography.Text code>{code}</Typography.Text> },
    { title: '类型', dataIndex: 'type', key: 'type', width: 130,
      render: (type: string) => <Tag color={RULE_TYPE_COLOR[type]}>{RULE_TYPE_LABEL[type] ?? type}</Tag> },
    { title: '作用对象', dataIndex: 'target', key: 'target', width: 160,
      render: (target: string) => <Typography.Text code>{target}</Typography.Text> },
    { title: '谓词', dataIndex: 'predicate', key: 'predicate', width: 150,
      render: (pred: string) => PREDICATE_LABEL[pred] ?? pred },
    { title: '参数', dataIndex: 'params', key: 'params',
      render: (params: string | null) => (
        <Typography.Text style={{ fontSize: 12 }} ellipsis={{ tooltip: paramsPreview(params) }}>
          {paramsPreview(params)}
        </Typography.Text>
      ) },
    { title: '严格度', dataIndex: 'strictness', key: 'strictness', width: 110,
      render: (s: string) => <Tag color={STRICTNESS_COLOR[s]}>{STRICTNESS_LABEL[s] ?? s}</Tag> },
    { title: '状态', dataIndex: 'enabled', key: 'enabled', width: 90,
      render: (enabled: number) => <Tag color={enabled === 1 ? 'green' : 'default'}>
        {enabled === 1 ? '启用' : '停用'}</Tag> },
    ...(canManage ? [{
      title: '操作', dataIndex: 'id', key: 'actions', width: 130, resizable: false,
      render: (_: unknown, rule: Rule) => (
        <Space size={4}>
          <Button type="link" size="small" onClick={() => openEdit(rule)}>编辑</Button>
          <Popconfirm title={`确定删除规则「${rule.code}」？`} onConfirm={() => remove(rule)}>
            <Button type="link" danger size="small">删除</Button>
          </Popconfirm>
        </Space>
      ),
    }] : []),
  ]

  const meta = predicateMeta(predicate)

  return (
    <>
      <Space wrap style={{ marginBottom: 12 }}>
        <span>规范档：</span>
        <Select style={{ minWidth: 280 }} placeholder="选择一个规范档" value={profileId}
          onChange={onProfileIdChange} options={profiles.map((p) => ({
            value: p.id,
            label: `${p.name}（${p.scope === 'GLOBAL' ? '平台级' : '项目级'}）`,
          }))} />
        {currentProfile?.scope === 'GLOBAL' && <Tag color="purple">平台级 · 所有项目生效</Tag>}
        {canManage && (
          <Button type="primary" icon={<PlusOutlined />} disabled={!profileId} onClick={openCreate}>
            新建规则
          </Button>
        )}
      </Space>

      {!profiles.length && (
        <Alert type="info" showIcon style={{ marginBottom: 12 }}
          message="还没有规范档" description="先到「规范档」页签新建一个，再回来给它配规则。" />
      )}

      <DataTable tableKey="policy.rules" dataSource={rules} loading={loading}
        rowKey="id" columns={columns}
        search={{ placeholder: '搜规则码 / 提示文案', onKeyword: (kw) => { setPageNum(1); setKeyword(kw) } }}
        pagination={{
          current: pageNum, pageSize, total, showSizeChanger: true,
          showTotal: (count) => `共 ${count} 条`,
          onChange: (page, size) => { setPageNum(page); setPageSize(size) },
        }} />

      <Modal title={editing ? '编辑规则' : '新建规则'} open={formOpen} width={640}
        onCancel={() => setFormOpen(false)} onOk={submit} destroyOnHidden>
        <Form form={form} layout="vertical">
          <Form.Item label="规则码" name="code"
            rules={[{ required: true, message: '请输入规则码' }]}
            extra="全局唯一，建议形如 defect.transition.verified.requireCase">
            <Input placeholder="defect.transition.verified.requireCase" />
          </Form.Item>
          <Form.Item label="类型" name="type" rules={[{ required: true }]}>
            <Radio.Group>
              {RULE_TYPES.map((t) => <Radio key={t.value} value={t.value}>{t.label}</Radio>)}
            </Radio.Group>
          </Form.Item>
          <Form.Item label="作用对象（target）" name="target"
            rules={[{ required: true, message: '请输入作用对象' }]}
            extra="实体:动作；后缀 :* 可通配（如 defect:* 匹配缺陷的全部动作）">
            <AutoComplete options={TARGET_SUGGESTIONS.map((t) => ({ value: t }))}
              placeholder="defect:create" />
          </Form.Item>
          <Form.Item label="谓词" name="predicate" rules={[{ required: true }]}>
            <Select options={PREDICATES.map((p) => ({ value: p.value, label: `${p.label}（${p.value}）` }))} />
          </Form.Item>

          {(meta?.params.length ?? 0) > 0 ? (
            meta!.params.map((field) => (
              <Form.Item key={field.name} label={field.label} name={['params', field.name]}>
                {renderParamControl(field)}
              </Form.Item>
            ))
          ) : (
            <Alert type="info" showIcon style={{ marginBottom: 16 }}
              message="该谓词无需参数" description={meta?.note} />
          )}
          {meta?.note && (meta.params.length > 0) && (
            <Typography.Text type="secondary" style={{ fontSize: 12 }}>
              <QuestionCircleOutlined /> {meta.note}
            </Typography.Text>
          )}

          <Form.Item label="严格度" name="strictness" rules={[{ required: true }]}
            style={{ marginTop: 16 }}>
            <Radio.Group>
              {STRICTNESS.map((s) => <Radio key={s.value} value={s.value}>{s.label}</Radio>)}
            </Radio.Group>
          </Form.Item>
          <Form.Item label="违规提示文案" name="message"
            extra="阻断时直接回给用户，建议含整改指引">
            <Input.TextArea rows={2} placeholder="如：流转到「已验证」前必须先关联测试用例" />
          </Form.Item>
          <Form.Item label="规范条目链接" name="doc_url">
            <Input placeholder="可选，指向组织规范文档" />
          </Form.Item>
          <Form.Item label="启用" name="enabled" valuePropName="checked">
            <Switch />
          </Form.Item>
        </Form>
      </Modal>
    </>
  )
}

/** 按参数类型渲染控件（text / number / list 多值 / select）。 */
function renderParamControl(field: ParamField) {
  switch (field.kind) {
    case 'number':
      return <InputNumber style={{ width: '100%' }} placeholder={field.placeholder} />
    case 'list':
      return <Select mode="tags" allowClear placeholder={field.placeholder} />
    case 'select':
      return <Select placeholder={field.placeholder} options={field.options} />
    default:
      return <Input placeholder={field.placeholder} />
  }
}

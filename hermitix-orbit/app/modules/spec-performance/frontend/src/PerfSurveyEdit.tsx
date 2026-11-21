import { useEffect, useMemo, useState } from 'react'
import { Button, Card, Checkbox, Empty, Input, InputNumber, message, Modal, Select, Space, Steps, Tag, Typography, Upload } from 'antd'
import { ArrowLeftOutlined, CheckOutlined, InboxOutlined, SaveOutlined } from '@ant-design/icons'
import { PageTitle, showError } from '@hermitix-orbit/plugin-ui'
import type { PluginPageProps } from '@hermitix-orbit/plugin-ui'

/** 性能调研·问卷式编辑整页（S-109，27 册 §5.2 + 用户 2026-11-13 定向）：
 *  分组分步（Steps）· 逐项按类型渲染 · 必填校验 · 进度保存（PUT items 整片）·
 *  自动项带来源标签 + ✓确认钮（origin/confirmed）。table 型行数组编辑随余片。 */
interface FieldRow {
  id: number
  fieldKey: string
  label: string
  section: string
  type: string
  optionsJson?: string
  hint?: string
  placeholder?: string
  required: number
  orderIndex: number
  enabled: number
  projectId: number
}

interface ItemRow {
  fieldKey: string
  valueText?: string
  origin: string
  originRef?: string
  confirmed: number
}

interface SurveyHeader {
  id: number
  name: string
  targetSystem?: string
  status: string
  origin: string
}

export default function PerfSurveyEdit({ http, navigate, params: routeParams, surveyId: surveyIdProp, onBack }:
  PluginPageProps & { surveyId?: number; onBack?: () => void }) {
  const surveyId = surveyIdProp ?? Number(routeParams?.id)
  const [fields, setFields] = useState<FieldRow[]>([])
  const [survey, setSurvey] = useState<SurveyHeader | null>(null)
  const [items, setItems] = useState<Record<string, ItemRow>>({})
  const [step, setStep] = useState(0)
  const [loading, setLoading] = useState(true)
  const [saving, setSaving] = useState(false)

  useEffect(() => {
    (async () => {
      if (!Number.isFinite(surveyId)) { setLoading(false); return }
      try {
        const [f, s] = await Promise.all([
          http.get<{ fields?: FieldRow[] }>('/api/v1/survey/fields'),
          http.get<{ survey?: SurveyHeader; items?: ItemRow[] }>(`/api/v1/surveys/${surveyId}`),
        ])
        const fieldList = ((f as unknown as { fields?: FieldRow[] }).fields ?? [])
          .filter((x) => x.enabled !== 0)
        setFields(fieldList)
        const sData = s as unknown as { survey?: SurveyHeader; items?: ItemRow[] }
        setSurvey(sData.survey ?? null)
        const map: Record<string, ItemRow> = {}
        for (const it of sData.items ?? []) map[it.fieldKey] = it
        setItems(map)
      } catch (e) {
        showError(e)
      } finally {
        setLoading(false)
      }
    })()
  }, [http, surveyId])

  const sections = useMemo(() => {
    const seen: string[] = []
    for (const f of fields) if (!seen.includes(f.section)) seen.push(f.section)
    return seen
  }, [fields])

  const setValue = (key: string, value: string | undefined) => {
    setItems((prev) => ({
      ...prev,
      [key]: { fieldKey: key, valueText: value, origin: prev[key]?.origin ?? 'MANUAL', originRef: prev[key]?.originRef, confirmed: prev[key]?.confirmed ?? 1 },
    }))
  }

  const confirmItem = (key: string) => {
    setItems((prev) => ({ ...prev, [key]: { ...prev[key], confirmed: 1 } }))
    message.success('已确认')
  }

  const save = async (finalize: boolean) => {
    if (!survey) return
    if (finalize) {
      const missing = fields.filter((f) => f.required === 1 && !(items[f.fieldKey]?.valueText ?? '').trim())
      if (missing.length > 0) {
        message.warning(`必填项未填：${missing.map((f) => f.label).join("、")}`)
        return
      }
    }
    setSaving(true)
    try {
      await http.put(`/api/v1/surveys/${surveyId}`, {
        name: survey.name,
        targetSystem: survey.targetSystem ?? '',
        status: finalize ? 'CONFIRMED' : survey.status,
        origin: survey.origin,
        items: fields.map((f) => ({
          fieldKey: f.fieldKey,
          valueText: items[f.fieldKey]?.valueText ?? '',
          origin: items[f.fieldKey]?.origin ?? 'MANUAL',
          originRef: items[f.fieldKey]?.originRef,
          confirmed: items[f.fieldKey]?.confirmed ?? 0,
        })),
      })
      message.success(finalize ? '已定稿' : '草稿已保存')
      setSurvey((prev) => (prev ? { ...prev, status: finalize ? 'CONFIRMED' : prev.status } : prev))
    } catch (e) {
      showError(e)
    } finally {
      setSaving(false)
    }
  }

  // —— S-109 文档解析：上传 → parse 预览（不落库）→ 逐项勾选采纳（合入 items origin=DOC）
  const [previews, setPreviews] = useState<{ fieldKey: string; valueText: string; originRef?: string }[]>([])
  const [picked, setPicked] = useState<Record<string, boolean>>({})
  const [parsing, setParsing] = useState(false)

  const parseDoc = async (file: File) => {
    setParsing(true)
    try {
      const b64 = await new Promise<string>((resolve, reject) => {
        const reader = new FileReader()
        reader.onload = () => resolve(String(reader.result).split(',')[1] ?? '')
        reader.onerror = () => reject(new Error('读取失败'))
        reader.readAsDataURL(file)
      })
      const res = await http.post<{ previews?: { fieldKey: string; valueText: string; originRef?: string }[] }>(`/api/v1/surveys/${surveyId}/parse`, { fileContent: b64, filename: file.name })
      const list = (res as unknown as { previews?: { fieldKey: string; valueText: string; originRef?: string }[] }).previews ?? []
      setPreviews(list)
      const pk: Record<string, boolean> = {}
      for (const it of list) pk[it.fieldKey] = true
      setPicked(pk)
      if (list.length === 0) message.info('未从文档解析出可采纳项——可调解析规则或人工填写')
    } catch (e) {
      showError(e)
    } finally {
      setParsing(false)
    }
    return false
  }

  const adopt = () => {
    let adopted = 0
    setItems((prev) => {
      const next = { ...prev }
      for (const pv of previews) {
        if (!picked[pv.fieldKey]) continue
        next[pv.fieldKey] = { fieldKey: pv.fieldKey, valueText: pv.valueText, origin: 'DOC', originRef: pv.originRef, confirmed: 0 }
        adopted++
      }
      return next
    })
    setPreviews([])
    message.success(`已采纳 ${adopted} 项（DOC 来源，逐项确认后生效）——记得保存`)
  }

  const renderItem = (f: FieldRow) => {
    const item = items[f.fieldKey]
    const value = item?.valueText ?? ''
    const options: { value: string; label: string }[] = (() => {
      if (!f.optionsJson) return []
      try { return JSON.parse(f.optionsJson) } catch { return [] }
    })()
    const control = (() => {
      switch (f.type) {
        case 'number':
          return <InputNumber style={{ width: 240 }} placeholder={f.placeholder} value={Number(value) || undefined}
            onChange={(v) => setValue(f.fieldKey, v === null || v === undefined ? '' : String(v))} />
        case 'textarea':
          return <Input.TextArea rows={3} placeholder={f.placeholder} value={value} onChange={(e) => setValue(f.fieldKey, e.target.value)} />
        case 'select':
          return <Select style={{ width: 260 }} placeholder={f.placeholder} allowClear value={value || undefined}
            options={options} onChange={(v) => setValue(f.fieldKey, v ? String(v) : '')} />
        case 'multiselect':
          return <Select style={{ width: 320 }} mode="multiple" placeholder={f.placeholder} allowClear
            value={value ? value.split(',') : []} options={options}
            onChange={(v) => setValue(f.fieldKey, v.join(','))} />
        case 'date':
          return <Input style={{ width: 200 }} placeholder={f.placeholder ?? 'YYYY-MM-DD'} value={value} onChange={(e) => setValue(f.fieldKey, e.target.value)} />
        case 'table':
          return <Input.TextArea rows={4} placeholder={`${f.placeholder ?? ''}（表格行编辑随余片；当前以 JSON 行数组文本编辑）`}
            value={value} onChange={(e) => setValue(f.fieldKey, e.target.value)} />
        default:
          return <Input style={{ width: 360 }} placeholder={f.placeholder} value={value} onChange={(e) => setValue(f.fieldKey, e.target.value)} />
      }
    })()
    const autoOrigin = item?.origin === 'DOC' || item?.origin === 'DEFAULT'
    return (
      <div key={f.fieldKey} style={{ marginBottom: 20 }}>
        <Space wrap align="center" style={{ marginBottom: 6 }}>
          <Typography.Text strong>{f.label}</Typography.Text>
          {f.required === 1 && <Typography.Text type="danger">*</Typography.Text>}
          {autoOrigin && <Tag color="blue">{item?.origin === 'DOC' ? (item?.originRef ?? '文档解析') : '默认值'}</Tag>}
          {autoOrigin && (item?.confirmed ?? 0) === 0 && (
            <Button size="small" icon={<CheckOutlined />} onClick={() => confirmItem(f.fieldKey)}>确认</Button>
          )}
          {autoOrigin && (item?.confirmed ?? 0) === 1 && <Tag color="green">已确认</Tag>}
        </Space>
        <div>
          {control}
          {f.hint && <Typography.Paragraph type="secondary" style={{ fontSize: 12, marginBottom: 0, marginTop: 4 }}>ⓘ {f.hint}</Typography.Paragraph>}
        </div>
      </div>
    )
  }

  if (loading) return <Card loading />
  if (!survey) return <Card><Empty description="调研表不存在" /></Card>

  const stepFields = fields.filter((f) => f.section === sections[step])

  return (
    <Card title={
      <Space>
        <Button size="small" icon={<ArrowLeftOutlined />} onClick={() => (onBack ? onBack() : navigate?.('/perf/surveys'))} />
        <PageTitle text={survey.name} />
        {survey.status === 'CONFIRMED' ? <Tag color="green">定稿</Tag> : <Tag>草稿</Tag>}
      </Space>
    } extra={
      <Upload accept=".docx" showUploadList={false} beforeUpload={(file) => { void parseDoc(file); return false }}>
        <Button size="small" icon={<InboxOutlined />} loading={parsing}>从文档生成初稿</Button>
      </Upload>
    }>
      <Modal open={previews.length > 0} title="文档解析预览（不落库——勾选采纳）" width={640}
        okText="采纳勾选项" cancelText="放弃"
        okButtonProps={{ disabled: Object.values(picked).every((v) => !v) }}
        onOk={() => adopt()} onCancel={() => setPreviews([])}>
        <Space direction="vertical" style={{ width: '100%' }}>
          {previews.map((pv) => (
            <Space key={pv.fieldKey} align="start" style={{ width: '100%' }}>
              <Checkbox checked={picked[pv.fieldKey] ?? false}
                onChange={(e) => setPicked((prev) => ({ ...prev, [pv.fieldKey]: e.target.checked }))} />
              <div>
                <Typography.Text strong>{pv.fieldKey}</Typography.Text>
                <Typography.Paragraph style={{ marginBottom: 0 }}>{pv.valueText}</Typography.Paragraph>
                {pv.originRef && <Tag color="blue">{pv.originRef}</Tag>}
              </div>
            </Space>
          ))}
        </Space>
      </Modal>

      <Steps size="small" current={step} items={sections.map((sec) => ({ title: sec }))}
        onChange={(v) => setStep(v)} style={{ marginBottom: 24 }} />
      {stepFields.map((f) => renderItem(f))}
      <Space style={{ marginTop: 16 }}>
        <Button disabled={step === 0} onClick={() => setStep((v) => Math.max(0, v - 1))}>上一步</Button>
        <Button type="primary" ghost icon={<SaveOutlined />} loading={saving} onClick={() => void save(false)}>保存草稿</Button>
        {step < sections.length - 1
          ? <Button type="primary" onClick={() => { void save(false); setStep((v) => v + 1) }}>下一步</Button>
          : <Button type="primary" loading={saving} onClick={() => void save(true)}>定稿（全项必填校验）</Button>}
      </Space>
    </Card>
  )
}

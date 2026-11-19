import { useCallback, useEffect, useState } from 'react'
import { Button, Input, Modal, Popconfirm, Select, Space, Switch, Tag, Typography, message } from 'antd'
import { PlusOutlined } from '@ant-design/icons'
import { MarkdownEditor, showError } from '@hermitix-orbit/plugin-ui'
import type { PluginPageProps } from '@hermitix-orbit/plugin-ui'

/**
 * 规则库管理（H-诊断）：维护「命中关键词 → 建议 / 排查方向」的规则。平台级（所有项目共用）。
 */
interface Rule {
  id: number; scope: string; name: string; keywords: string; advice?: string | null; enabled: number
}

const SCOPES = [
  { value: 'ALL', label: '通用' }, { value: 'DB', label: '数据库' }, { value: 'JVM', label: 'JVM' },
  { value: 'NETWORK', label: '网络' }, { value: 'APP', label: '应用' },
]

export default function DiagRulesModal({ http, open, canCreate, canEdit, canDelete, onClose }: {
  http: PluginPageProps['http']; open: boolean
  canCreate: boolean; canEdit: boolean; canDelete: boolean; onClose: () => void
}) {
  const [rules, setRules] = useState<Rule[]>([])
  const [editingId, setEditingId] = useState<number | null>(null)
  const [form, setForm] = useState({ scope: 'ALL', name: '', keywords: '', advice: '', enabled: true })
  const [busy, setBusy] = useState(false)

  const load = useCallback(async () => {
    setRules((await http.get<Rule[]>('/api/v1/diag-rules')) ?? [])
  }, [http])
  useEffect(() => { if (open) void load() }, [open, load])

  function reset() {
    setEditingId(null)
    setForm({ scope: 'ALL', name: '', keywords: '', advice: '', enabled: true })
  }

  function edit(rule: Rule) {
    setEditingId(rule.id)
    setForm({ scope: rule.scope, name: rule.name, keywords: rule.keywords, advice: rule.advice ?? '', enabled: rule.enabled !== 0 })
  }

  async function submit() {
    if (!form.name.trim() || !form.keywords.trim()) {
      message.error('请填写规则名称与关键词')
      return
    }
    setBusy(true)
    try {
      const payload = { scope: form.scope, name: form.name.trim(), keywords: form.keywords.trim(),
        advice: form.advice, enabled: form.enabled }
      if (editingId) {
        await http.put(`/api/v1/diag-rules/${editingId}`, payload)
      } else {
        await http.post('/api/v1/diag-rules', payload)
      }
      message.success('已保存')
      reset()
      await load()
    } catch (cause) {
      showError(cause)
    } finally {
      setBusy(false)
    }
  }

  async function toggle(rule: Rule, enabled: boolean) {
    try {
      await http.put(`/api/v1/diag-rules/${rule.id}`, {
        scope: rule.scope, name: rule.name, keywords: rule.keywords, advice: rule.advice, enabled,
      })
      await load()
    } catch (cause) {
      showError(cause)
    }
  }

  async function remove(rule: Rule) {
    try {
      await http.del(`/api/v1/diag-rules/${rule.id}`)
      await load()
    } catch (cause) {
      showError(cause)
    }
  }

  return (
    <Modal title="规则库（命中关键词 → 给建议）" open={open} onCancel={onClose} footer={null} width={820} destroyOnHidden>
      <Typography.Paragraph type="secondary" style={{ fontSize: 12 }}>
        分析时把「现象 + 全部线索文本」汇总，规则关键词**任一命中**即给出建议。规则为**平台级**，所有项目共用。
      </Typography.Paragraph>
      <Space orientation="vertical" size={8} style={{ display: 'flex', maxHeight: 300, overflow: 'auto' }}>
        {rules.map((rule) => (
          <Space key={rule.id} size={8} style={{ display: 'flex', justifyContent: 'space-between' }}>
            <Space size={8} wrap>
              <Switch size="small" checked={rule.enabled !== 0} disabled={!canEdit} onChange={(value) => void toggle(rule, value)} />
              <Tag color="blue">{SCOPES.find((s) => s.value === rule.scope)?.label ?? rule.scope}</Tag>
              <Typography.Text strong style={{ fontSize: 13 }}>{rule.name}</Typography.Text>
              <Typography.Text type="secondary" style={{ fontSize: 12 }}>{rule.keywords}</Typography.Text>
            </Space>
            {canEdit && (
              <Space size={2}>
                <Typography.Link style={{ fontSize: 12 }} onClick={() => edit(rule)}>编辑</Typography.Link>
                {canDelete && (
                  <Popconfirm title={`删除规则「${rule.name}」？`} onConfirm={() => void remove(rule)}>
                    <Typography.Link type="danger" style={{ fontSize: 12 }}>删除</Typography.Link>
                  </Popconfirm>
                )}
              </Space>
            )}
          </Space>
        ))}
      </Space>

      {(canCreate || canEdit) && (
        <div style={{ borderTop: '1px solid #f0f0f0', marginTop: 12, paddingTop: 12 }}>
          <Space orientation="vertical" size={8} style={{ display: 'flex' }}>
            <Space size={8}>
              <Select style={{ width: 110 }} value={form.scope}
                onChange={(value) => setForm((p) => ({ ...p, scope: value }))} options={SCOPES} />
              <Input style={{ width: 220 }} placeholder="规则名称" value={form.name}
                onChange={(event) => setForm((p) => ({ ...p, name: event.target.value }))} />
              <Input style={{ width: 320 }} placeholder="关键词（逗号分隔，任一命中即触发）" value={form.keywords}
                onChange={(event) => setForm((p) => ({ ...p, keywords: event.target.value }))} />
            </Space>
            <MarkdownEditor value={form.advice}
              onChange={(advice) => setForm((p) => ({ ...p, advice }))} />
            <Space>
              <Button type="primary" icon={<PlusOutlined />} loading={busy} onClick={() => void submit()}>
                {editingId ? '保存修改' : '新增规则'}
              </Button>
              {editingId && <Button onClick={reset}>取消编辑</Button>}
            </Space>
          </Space>
        </div>
      )}
    </Modal>
  )
}

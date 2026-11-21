import { useEffect, useState } from 'react'
import type { PluginPageProps } from '@hermitix-orbit/plugin-ui'

interface Milestone { id?: number; name: string; dueDate?: string; status: string; note?: string }

/** 立项单详情（LC-01）：单头信息 + 里程碑时间轴（整组行内编辑，PUT 同步）。 */
export default function CharterDetail({ http, params }: PluginPageProps) {
  const id = params?.id
  const [charter, setCharter] = useState<Record<string, unknown> | null>(null)
  const [milestones, setMilestones] = useState<Milestone[]>([])
  const [saving, setSaving] = useState(false)

  useEffect(() => {
    if (!id) return
    http.get<Record<string, unknown>>(`/api/v1/charters/${id}`)
      .then((data) => {
        setCharter(data)
        setMilestones((data?.milestones as Milestone[]) ?? [])
      })
      .catch(() => undefined)
  }, [http, id])

  const save = async () => {
    if (!id) return
    setSaving(true)
    try {
      await http.put(`/api/v1/charters/${id}/milestones`, { milestones })
    } finally {
      setSaving(false)
    }
  }

  const activate = async () => {
    if (!id) return
    setSaving(true)
    try {
      await http.post(`/api/v1/charters/${id}/activate`, {})
      const data = await http.get<Record<string, unknown>>(`/api/v1/charters/${id}`)
      setCharter(data)
    } finally {
      setSaving(false)
    }
  }

  return (
    <div style={{ padding: 16 }}>
      <h2>{String(charter?.title ?? '立项单详情')}</h2>
      <p>状态：{String(charter?.status ?? '-')}　客户：{String(charter?.customer ?? '-')}</p>
      <h3>里程碑时间轴</h3>
      <table style={{ width: '100%', borderCollapse: 'collapse' }}>
        <tbody>
          {milestones.map((m, i) => (
            <tr key={i}>
              <td style={{ padding: 6, width: '40%' }}>
                <input value={m.name} onChange={(e) => {
                  const next = milestones.slice()
                  next[i] = { ...m, name: e.target.value }
                  setMilestones(next)
                }} style={{ width: '95%' }} />
              </td>
              <td style={{ padding: 6, width: '25%' }}>
                <input type='date' value={m.dueDate ?? ''} onChange={(e) => {
                  const next = milestones.slice()
                  next[i] = { ...m, dueDate: e.target.value }
                  setMilestones(next)
                }} />
              </td>
              <td style={{ padding: 6, width: '20%' }}>
                <select value={m.status} onChange={(e) => {
                  const next = milestones.slice()
                  next[i] = { ...m, status: e.target.value }
                  setMilestones(next)
                }}>
                  <option value='PENDING'>未达成</option>
                  <option value='MET'>已达成</option>
                  <option value='MISSED'>已错失</option>
                </select>
              </td>
              <td style={{ padding: 6 }}>
                <button onClick={() => setMilestones(milestones.filter((_, j) => j !== i))}>删除</button>
              </td>
            </tr>
          ))}
        </tbody>
      </table>
      <div style={{ marginTop: 12, display: 'flex', gap: 8 }}>
        <button onClick={() => setMilestones([...milestones, { name: '', status: 'PENDING' }])}>加一行</button>
        <button onClick={save} disabled={saving}>{saving ? '保存中' : '保存里程碑'}</button>
        {String(charter?.status ?? '') === 'DRAFT' && (
          <button onClick={activate} disabled={saving}>提交立项</button>
        )}
      </div>
    </div>
  )
}

import { useEffect, useState } from 'react'
import type { PluginPageProps } from '@hermitix-orbit/plugin-ui'

/** 立项单列表（LC-01）：项目内全量，倒序；点行进详情。 */
export default function CharterList({ http, navigate }: PluginPageProps) {
  const [rows, setRows] = useState<{ id: number; title: string; customer?: string; status: string }[]>([])

  useEffect(() => {
    http.get<{ id: number; title: string; customer?: string; status: string }[]>('/api/v1/charters')
      .then((list) => setRows(list ?? []))
      .catch(() => setRows([]))
  }, [http])

  return (
    <div style={{ padding: 16 }}>
      <h2>立项单</h2>
      <table style={{ width: '100%', borderCollapse: 'collapse' }}>
        <thead>
          <tr>
            <th style={{ textAlign: 'left', padding: 6 }}>标题</th>
            <th style={{ textAlign: 'left', padding: 6 }}>客户</th>
            <th style={{ textAlign: 'left', padding: 6 }}>状态</th>
          </tr>
        </thead>
        <tbody>
          {rows.map((row) => (
            <tr key={row.id} style={{ cursor: 'pointer' }}
                onClick={() => navigate(`/lifecycle/charters/${row.id}`)}>
              <td style={{ padding: 6 }}>{row.title}</td>
              <td style={{ padding: 6 }}>{row.customer ?? '-'}</td>
              <td style={{ padding: 6 }}>{row.status}</td>
            </tr>
          ))}
        </tbody>
      </table>
      {rows.length === 0 && <p>还没有立项单——新建表单随下一批交付。</p>}
    </div>
  )
}

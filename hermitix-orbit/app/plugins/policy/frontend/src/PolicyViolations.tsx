import { useCallback, useEffect, useState } from 'react'
import { Tag, Typography } from 'antd'
import { DataTable, showError } from '@hermitix-orbit/plugin-ui'
import type { PluginPageProps } from '@hermitix-orbit/plugin-ui'

/** 一条违规留痕（后端 `kernel.policyViolation.list` 原样返回，snake_case）。 */
interface Violation {
  id: number; rule_code: string; subject?: string | null; subject_id?: string | null
  action?: string | null; outcome: string; user_id?: string | null; project_id?: number | null
  work_type?: string | null; detail?: string | null; create_time?: string | null
}

/** outcome 取值来自 PolicyEnforcer：WARN（放行留痕）/ BLOCKED（短路拒绝）。 */
const OUTCOME_LABEL: Record<string, string> = { WARN: '提醒放行', BLOCKED: '已阻断' }
const OUTCOME_COLOR: Record<string, string> = { WARN: 'gold', BLOCKED: 'red' }

/** 从 detail（后端 Map.toString()，形如 `{message=..., ...}`）里抽提示文案展示。 */
function messageOf(detail?: string | null): string {
  if (!detail) return '—'
  const match = /\bmessage=([^,}]*)/.exec(detail)
  const text = match ? match[1] : detail
  return text.trim() || '—'
}

/**
 * 违规记录 Tab（只读）。
 *
 * <p>平台页走 `/api/v1/policies/violations`（全部项目）；WARN 与 BLOCKED 都留痕——对齐
 * ALCOA「可归因 / 同步记录」。此前这些接口无 UI，违规记录查不了。</p>
 */
export default function PolicyViolations({ http }: Pick<PluginPageProps, 'http'>) {
  const [rows, setRows] = useState<Violation[]>([])
  const [total, setTotal] = useState(0)
  const [pageNum, setPageNum] = useState(1)
  const [pageSize, setPageSize] = useState(20)
  const [keyword, setKeyword] = useState('')
  const [loading, setLoading] = useState(false)

  const load = useCallback(async () => {
    setLoading(true)
    try {
      const page = await http.get<{ list: Violation[]; total: number }>(
        '/api/v1/policies/violations', { pageNum, pageSize, keyword })
      setRows(page.list ?? [])
      setTotal(page.total ?? 0)
    } catch (cause) {
      showError(cause)
    } finally {
      setLoading(false)
    }
  }, [http, pageNum, pageSize, keyword])

  useEffect(() => { void load() }, [load])

  const columns = [
    { title: '时间', dataIndex: 'create_time', key: 'create_time', width: 170,
      render: (t: string | null) => t ?? '—' },
    { title: '规则码', dataIndex: 'rule_code', key: 'rule_code', width: 220,
      render: (code: string) => <Typography.Text code>{code}</Typography.Text> },
    { title: '结果', dataIndex: 'outcome', key: 'outcome', width: 100,
      render: (o: string) => <Tag color={OUTCOME_COLOR[o]}>{OUTCOME_LABEL[o] ?? o}</Tag> },
    { title: '对象', key: 'subject', width: 150,
      render: (_: unknown, r: Violation) => r.subject
        ? `${r.subject}${r.subject_id ? '#' + r.subject_id : ''}` : '—' },
    { title: '动作', dataIndex: 'action', key: 'action', width: 110,
      render: (a: string | null) => a ?? '—' },
    { title: '项目', dataIndex: 'project_id', key: 'project_id', width: 90,
      render: (p: number | null) => (p == null ? '—' : String(p)) },
    { title: '操作人', dataIndex: 'user_id', key: 'user_id', width: 110,
      render: (u: string | null) => u ?? '—' },
    { title: '提示', dataIndex: 'detail', key: 'detail',
      render: (detail: string | null) => (
        <Typography.Text style={{ fontSize: 12 }} ellipsis={{ tooltip: detail ?? '' }}>
          {messageOf(detail)}
        </Typography.Text>
      ) },
  ]

  return (
    <DataTable tableKey="policy.violations" dataSource={rows} loading={loading}
      rowKey="id" columns={columns}
      search={{ placeholder: '搜规则码 / 详情', onKeyword: (kw) => { setPageNum(1); setKeyword(kw) } }}
      pagination={{
        current: pageNum, pageSize, total, showSizeChanger: true,
        showTotal: (count) => `共 ${count} 条`,
        onChange: (page, size) => { setPageNum(page); setPageSize(size) },
      }} />
  )
}

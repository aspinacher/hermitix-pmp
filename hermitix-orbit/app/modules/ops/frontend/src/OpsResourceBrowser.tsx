import { useCallback, useEffect, useMemo, useState } from 'react'
import { Button, Card, Drawer, Input, Space, Tag, Typography, message } from 'antd'
import { DataTable, PageTitle, showError } from '@hermitix-orbit/plugin-ui'
import type { DataTableColumn, PluginPageProps } from '@hermitix-orbit/plugin-ui'

/**
 * **资源浏览器**（S-309 R4-M2，42 册 §4.4）——资源模型的用户可见主界面。
 *
 * <p>kind 分栏**动态取**资源种类注册表（GET /ops/resources，不硬编码 kind 清单——
 * 新 kind 注册即出现在分栏里）；列表打统一资源 API（/ops/resources/{plural}）；
 * label 筛选（服务端 labelSelector）；详情抽屉看 **labels/spec/status 原文**（YAML 视图）。</p>
 *
 * <p>EngineInstall kind 有专属状态列（Pending/Installing/Installed/Failed 四色 Tag）。</p>
 */
interface ResourceRow {
  id: number
  name: string
  namespace?: string
  labels?: string
  spec?: string
  status?: string
  modifyTime?: string
}

interface ResourceKind {
  kind: string
  plural: string
  description: string
}

export default function OpsResourceBrowser(props: PluginPageProps) {
  const { http } = props
  const [kinds, setKinds] = useState<ResourceKind[]>([])
  const [plural, setPlural] = useState('actiontemplates')
  const [rows, setRows] = useState<ResourceRow[]>([])
  const [loading, setLoading] = useState(false)
  const [selector, setSelector] = useState('')
  const [detail, setDetail] = useState<ResourceRow | null>(null)

  const loadKinds = useCallback(async () => {
    try {
      setKinds(await http.get<ResourceKind[]>('/api/v1/ops/resources'))
    } catch (e) {
      showError(e)
    }
  }, [http])

  const loadRows = useCallback(async (p: string, sel: string) => {
    setLoading(true)
    try {
      const suffix = sel.trim() ? '?labelSelector=' + encodeURIComponent(sel.trim()) : ''
      setRows(await http.get<ResourceRow[]>('/api/v1/ops/resources/' + p + suffix))
    } catch (e) {
      showError(e)
      setRows([])
    } finally {
      setLoading(false)
    }
  }, [http])

  useEffect(() => { void loadKinds() }, [loadKinds])
  useEffect(() => { void loadRows(plural, selector) }, [plural, selector, loadRows])

  const parseStatus = (raw: unknown): Record<string, unknown> =>
    typeof raw === 'string' ? (JSON.parse(raw) as Record<string, unknown>) : ((raw as Record<string, unknown>) ?? {})

  const columns: DataTableColumn<ResourceRow>[] = useMemo(() => {
    const base: DataTableColumn<ResourceRow>[] = [
      { title: '名称', dataIndex: 'name', minWidth: 220 },
      { title: 'namespace', dataIndex: 'namespace', width: 100 },
    ]
    if (plural === 'engineinstalls') {
      base.push({
        title: '状态', key: 'phase', width: 120,
        render: (_, row) => {
          const phase = String(parseStatus(row.status).phase ?? '—')
          const color = phase === 'Installed' ? 'green' : phase === 'Failed' ? 'red'
            : phase === 'Installing' ? 'blue' : 'default'
          return <Tag color={color}>{phase}</Tag>
        },
      })
    }
    base.push({ title: '更新时间', dataIndex: 'modifyTime', width: 170 })
    return base
  }, [plural])

  const detailYaml = useMemo(() => {
    if (!detail) return ''
    const pick = (v: unknown) => (typeof v === 'string' ? v : JSON.stringify(v, null, 2))
    return [
      '# labels', pick(detail.labels), '',
      '# spec', pick(detail.spec), '',
      '# status', pick(detail.status),
    ].join('\n')
  }, [detail])

  return (
    <div style={{ display: 'flex', gap: 12, padding: 12 }}>
      {/* kind 分栏（动态取注册表——新 kind 注册即出现，不硬编码） */}
      <Card size="small" title="资源种类" style={{ width: 230, flexShrink: 0 }}>
        {kinds.map((k) => (
          <div
            key={k.plural}
            onClick={() => setPlural(k.plural)}
            style={{
              padding: '6px 8px', borderRadius: 6, cursor: 'pointer', marginBottom: 2,
              background: k.plural === plural ? '#e6f4ff' : 'transparent',
              fontWeight: k.plural === plural ? 600 : 400,
            }}
          >
            <Typography.Text strong={k.plural === plural}>{k.kind}</Typography.Text>
            <div style={{ fontSize: 12, color: '#888' }}>{k.description}</div>
          </div>
        ))}
      </Card>

      <div style={{ flex: 1, minWidth: 0 }}>
        <PageTitle text="资源浏览器" />
        <Space style={{ marginBottom: 8 }} wrap>
          <Input
            placeholder="label 筛选：k=v[,k2=v2]"
            value={selector}
            onChange={(e) => setSelector(e.target.value)}
            style={{ width: 280 }}
            allowClear
          />
          <Button onClick={() => void loadRows(plural, selector)}>刷新</Button>
        </Space>

        <DataTable<ResourceRow>
          tableKey={'ops.browser.' + plural}
          columns={columns}
          dataSource={rows}
          loading={loading}
          onRow={(row) => ({ onClick: () => setDetail(row), style: { cursor: 'pointer' } })}
        />

        <Drawer
          title={detail ? detail.name : ''}
          open={detail != null}
          onClose={() => setDetail(null)}
          width={560}
          extra={detail ? (
            <Button size="small" onClick={() => {
              void navigator.clipboard?.writeText(detailYaml)
              message.success('已复制')
            }}>复制 YAML</Button>
          ) : undefined}
        >
          {detail && (
            <pre style={{ background: '#f6f6f6', padding: 12, borderRadius: 8, fontSize: 12, whiteSpace: 'pre-wrap' }}>
              {detailYaml}
            </pre>
          )}
        </Drawer>
      </div>
    </div>
  )
}

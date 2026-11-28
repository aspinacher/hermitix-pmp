import { useCallback, useEffect, useState } from 'react'
import { Alert, Button, Card } from 'antd'
import { PageTitle, useOptions } from '@hermitix-orbit/plugin-ui'
import type { PluginPageProps } from '@hermitix-orbit/plugin-ui'
import DefectStatsBar from './DefectStatsBar'
import type { DefectStats } from './DefectStatsBar'
import { DEFECT_STATUS, DEFAULT_DEFECT_STATUSES, SEVERITY_COLOR } from './defectConstants'

/** 缺陷统计页：按状态与严重度展示当前工作空间的缺陷分布。 */
export default function DefectStatsPage({ http }: PluginPageProps) {
  const [stats, setStats] = useState<DefectStats | null>(null)
  const [loading, setLoading] = useState(true)
  const [error, setError] = useState<string | null>(null)
  const { options: statusOptions } = useOptions(http, 'defect.status.options', DEFAULT_DEFECT_STATUSES)
  const statusLabel = (value?: string) => statusOptions.find((option) => option.value === value)?.label ?? value

  const load = useCallback(async () => {
    setLoading(true)
    setError(null)
    try {
      setStats(await http.get<DefectStats>('/api/v1/defects/statistics'))
    } catch (cause) {
      setStats(null)
      setError((cause as Error).message)
    } finally {
      setLoading(false)
    }
  }, [http])

  useEffect(() => { void load() }, [load])

  return (
    <Card
      title={<PageTitle text="缺陷统计" topic="defect.stats" />}
      loading={loading}
      extra={<Button onClick={() => void load()} loading={loading}>刷新</Button>}
    >
      {error ? (
        <Alert
          type="error"
          showIcon
          message="读取缺陷统计失败"
          description={error}
          action={<Button size="small" onClick={() => void load()}>重试</Button>}
        />
      ) : (
        <DefectStatsBar
          stats={stats}
          statusLabel={statusLabel}
          statusColor={DEFECT_STATUS}
          severityColor={SEVERITY_COLOR}
        />
      )}
    </Card>
  )
}

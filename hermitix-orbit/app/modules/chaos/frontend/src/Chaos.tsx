import { useEffect, useState } from 'react'
import { Card, Empty, Typography } from 'antd'
import type { PluginPageProps } from '@hermitix-orbit/plugin-ui'

/**
 * 混沌演练（路由 `/chaos`，仅「混沌测试」工作空间出现）：模块**规划中**，先在主导航占位。
 * 后续做故障注入 / 演练编排 / 稳态校验时，这里换成本模块的真实页面。
 */
export default function Chaos({ http }: PluginPageProps) {
  const [info, setInfo] = useState<{ module?: string; note?: string } | null>(null)
  useEffect(() => {
    http.get<{ module: string; note: string }>('/api/v1/chaos')
      .then(setInfo)
      .catch(() => undefined)
  }, [http])
  return (
    <Card title={info?.module ?? '混沌演练'}>
      <Empty
        image={Empty.PRESENTED_IMAGE_SIMPLE}
        description={<Typography.Text type="secondary">{info?.note ?? '功能规划中'}</Typography.Text>}
      />
    </Card>
  )
}

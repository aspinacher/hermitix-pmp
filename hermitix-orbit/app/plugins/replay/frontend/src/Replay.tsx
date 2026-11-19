import { useEffect, useState } from 'react'
import { Card, Empty, Typography } from 'antd'
import type { PluginPageProps } from '@hermitix-orbit/plugin-ui'

/**
 * 流量回放（路由 `/replay`，仅「流量回放测试」工作空间出现）：模块**规划中**，先在主导航占位。
 * 后续做录制 / 回放 / 结果比对时，这里换成本模块的真实页面。
 */
export default function Replay({ http }: PluginPageProps) {
  const [info, setInfo] = useState<{ module?: string; note?: string } | null>(null)
  useEffect(() => {
    http.get<{ module: string; note: string }>('/api/v1/replay')
      .then(setInfo)
      .catch(() => undefined)
  }, [http])
  return (
    <Card title={info?.module ?? '流量回放'}>
      <Empty
        image={Empty.PRESENTED_IMAGE_SIMPLE}
        description={<Typography.Text type="secondary">{info?.note ?? '功能规划中'}</Typography.Text>}
      />
    </Card>
  )
}

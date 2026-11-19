import { useEffect, useState } from 'react'
import { Card, Empty, Typography } from 'antd'
import type { PluginPageProps } from '@hermitix-orbit/plugin-ui'

/**
 * 精准测试（路由 `/precise`，仅「精准测试」工作空间出现）：模块**规划中**，先在主导航占位。
 * 后续做需求-代码-用例精准关联 / 变更影响面分析 / 覆盖率驱动时，这里换成本模块的真实页面。
 */
export default function Precise({ http }: PluginPageProps) {
  const [info, setInfo] = useState<{ module?: string; note?: string } | null>(null)
  useEffect(() => {
    http.get<{ module: string; note: string }>('/api/v1/precise')
      .then(setInfo)
      .catch(() => undefined)
  }, [http])
  return (
    <Card title={info?.module ?? '精准测试'}>
      <Empty
        image={Empty.PRESENTED_IMAGE_SIMPLE}
        description={<Typography.Text type="secondary">{info?.note ?? '功能规划中'}</Typography.Text>}
      />
    </Card>
  )
}

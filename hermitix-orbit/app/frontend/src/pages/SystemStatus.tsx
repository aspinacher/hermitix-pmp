import { useEffect, useState } from 'react'
import { Alert, Card, Descriptions, Space, Statistic, Tag, Typography } from 'antd'
import { http } from '../api/http'
import type { SystemInfo } from '../api/types'

/**
 * 系统状态（仅平台管理员）。
 *
 * <p>数据来自 `GET /api/v1/system/info`：版本、构建时间、运行时长、数据库、Redis 与插件统计。
 * 把它放在宿主而非插件里，是因为它描述的是**平台本身**——没有插件时也必须看得到。</p>
 */
export default function SystemStatus() {
  const [info, setInfo] = useState<SystemInfo | null>(null)
  const [error, setError] = useState<string | null>(null)
  /** 用于把「启动时刻」换算成运行时长；每分钟刷新一次 */
  const [now, setNow] = useState(() => Date.now())

  useEffect(() => {
    http
      .get<SystemInfo>('/api/v1/system/info')
      .then(setInfo)
      .catch((cause: Error) => setError(cause.message))
    const timer = setInterval(() => setNow(Date.now()), 60_000)
    return () => clearInterval(timer)
  }, [])

  if (error) {
    return <Alert type="error" showIcon message="读取系统状态失败" description={error} />
  }

  const uptime = info?.startTime ? formatDuration(now - info.startTime) : '—'

  return (
    <Space orientation="vertical" size={16} style={{ display: 'flex' }}>
      <Card title="系统状态" loading={!info}>
        <Space size={48} wrap>
          <Statistic title="运行时长" value={uptime} />
          <Statistic title="插件" value={info ? `${info.plugins.enabled} / ${info.plugins.total}` : '—'} />
          <Statistic title="Redis" value={info?.redisEnabled ? '已启用' : '未启用'} />
        </Space>
      </Card>

      <Card title="运行信息">
        <Descriptions
          column={1}
          items={[
            { key: 'version', label: '版本', children: info?.version ?? '—' },
            { key: 'buildTime', label: '构建时间', children: info?.buildTime ?? '—' },
            {
              key: 'startTime',
              label: '启动时间',
              children: info?.startTime ? new Date(info.startTime).toLocaleString() : '—',
            },
            { key: 'database', label: '数据库', children: info?.database ?? '—' },
            {
              key: 'profiles',
              label: '激活配置',
              children:
                info?.profiles && info.profiles.length > 0 ? (
                  <Space size={4} wrap>
                    {info.profiles.map((profile) => (
                      <Tag key={profile}>{profile}</Tag>
                    ))}
                  </Space>
                ) : (
                  '默认'
                ),
            },
          ]}
        />
        <Typography.Text type="secondary" style={{ fontSize: 12 }}>
          数据库与 Redis 为**可降级**能力：没有 Redis 也能启动与登录，缓存只是优化。
        </Typography.Text>
      </Card>
    </Space>
  )
}

/** 把毫秒时长格式化成「x天 y小时 z分」 */
function formatDuration(millis: number): string {
  const minutes = Math.floor(millis / 60_000)
  const days = Math.floor(minutes / (60 * 24))
  const hours = Math.floor((minutes % (60 * 24)) / 60)
  const rest = minutes % 60
  if (days > 0) {
    return `${days} 天 ${hours} 小时`
  }
  if (hours > 0) {
    return `${hours} 小时 ${rest} 分`
  }
  return `${rest} 分`
}

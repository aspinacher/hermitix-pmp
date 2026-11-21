import { Tag, Tooltip, Typography } from 'antd'
import { theme } from 'antd'
import type { MockInstanceLite } from './mockOps'

/**
 * **实例状态面板**（S-221）：把「运行时」与「交易」两条线**分开显示**。
 *
 * <p>为什么要分两条线：它们本来就是两件事——运行时线问「这个挡板跑起来没有」，
 * 交易线问「这个挡板对外答什么」。原先只有一个 {@code status} 徽标（RUNNING/STOPPED），
 * 「现在跑的是哪版规则」**完全看不出来**。</p>
 *
 * <p><b>为什么单独一个组件</b>：{@code MockScriptIde.tsx} 已 1200+ 行（S-210 的 500 行门禁
 * 是**结构债**，本项不背锅但也不让它更糟）——这块自成一体，抽出后两边都好读。</p>
 */

/** 交易规则的一行（只用到两个字段）。 */
interface RuleLite {
  enabled?: number
}

/** 状态面板需要的实例字段。 */
export interface StatusInstance extends MockInstanceLite {
  /** 最后一次**打包**的时间（S-221）：打包是纯计算，产出在平台侧。 */
  lastPackTime?: string
  /** 最后一次**下发**的时间（S-221）：下发把交易组投到了目标机。 */
  lastDispatchTime?: string
}

export default function MockInstanceStatus({
  instance, rules,
}: {
  instance: StatusInstance | null
  rules: RuleLite[]
}) {
  const { token } = theme.useToken()

  if (!instance) {
    return null
  }

  const enabledCount = rules.filter((row) => row.enabled === 1).length

  return (
    <div
      data-ide-status-panel="1"
      style={{
        display: 'flex', alignItems: 'center', gap: 18, flexWrap: 'wrap',
        padding: '5px 12px', fontSize: 12,
        borderBottom: `1px solid ${token.colorBorderSecondary}`,
        background: token.colorFillQuaternary, color: token.colorTextSecondary,
      }}
    >
      {/* 运行时线 */}
      <span style={{ display: 'inline-flex', alignItems: 'center', gap: 6 }}>
        <Typography.Text type="secondary" style={{ fontSize: 12 }}>运行时</Typography.Text>
        <Tooltip title="运行时制品：这个挡板用哪个 jar 跑（换它要重新启动）">
          <Tag color="blue" style={{ marginInlineEnd: 0 }}>
            {instance.deployArtifactId ? `制品 #${instance.deployArtifactId}` : '未选制品'}
          </Tag>
        </Tooltip>
        <Tooltip title="部署形态：容器（docker run）还是虚拟机（进程式）">
          <Tag style={{ marginInlineEnd: 0 }}>
            {instance.deployForm === 'CONTAINER' ? '容器' : '虚拟机'}
          </Tag>
        </Tooltip>
        <Tooltip title="交易口：运行时监听这个端口对外应答">
          <Tag style={{ marginInlineEnd: 0 }}>端口 {instance.httpPort}</Tag>
        </Tooltip>
        <Tag
          color={instance.status === 'RUNNING' ? 'green' : instance.status === 'STOPPED' ? 'default' : 'orange'}
          style={{ marginInlineEnd: 0 }}
        >
          {instance.status === 'RUNNING' ? '运行中'
            : instance.status === 'STOPPED' ? '已停止' : '未知'}
        </Tag>
      </span>

      {/* 交易线 */}
      <span style={{ display: 'inline-flex', alignItems: 'center', gap: 6 }}>
        <Typography.Text type="secondary" style={{ fontSize: 12 }}>交易</Typography.Text>
        <Tooltip title="规则总数 / 其中启用的（只有启用的才进包）">
          <Tag style={{ marginInlineEnd: 0 }}>
            规则 {rules.length}（启用 {enabledCount}）
          </Tag>
        </Tooltip>
        <Tooltip title="最后一次导出交易组（本机生成 zip）的时间">
          <Tag style={{ marginInlineEnd: 0 }}>导出 {formatTime(instance.lastPackTime)}</Tag>
        </Tooltip>
        <Tooltip title="最后一次生效到目标机（投放到目标机、运行时热加载）的时间">
          <Tag style={{ marginInlineEnd: 0 }}>生效 {formatTime(instance.lastDispatchTime)}</Tag>
        </Tooltip>
      </span>
    </div>
  )
}

/**
 * 时间戳格式化（状态面板用）。
 *
 * <p><b>为什么只取到分钟</b>：这两条时间戳是「刚才打了一次包」这种粒度，
 * 精确到秒反而看不过来；而且平台的时间戳本身精度就不统一（有的到秒、有的到毫秒）。</p>
 */
function formatTime(value?: string): string {
  if (!value) {
    return '未记录'
  }
  // 后端存的是 `yyyy-MM-dd HH:mm:ss` 形态；**去掉中间的 T**（有些路径存 ISO 形态）。
  const normalized = value.replace('T', ' ')
  return normalized.length > 16 ? normalized.slice(0, 16) : normalized
}

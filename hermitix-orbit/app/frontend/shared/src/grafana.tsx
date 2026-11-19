import { useEffect, useRef, useState } from 'react'
import { Card, Empty, Skeleton, Typography } from 'antd'

/**
 * **Grafana 集成的小工具**（宿主与插件共用）。
 *
 * <p>平台的定位：**不自绘指标图**——指标类图表一律由 Grafana 呈现（需求 10/12）。平台只做两件事：
 * ① 产数据（`/api/v1/system/metrics` 给 Prometheus，业务明细本来就在库里给 Grafana 的 MySQL 数据源直读）；
 * ② 把 Grafana 的面板**嵌进来**（`d-solo` 单面板 + `kiosk` 去外壳 + 模板变量）。</p>
 *
 * <p>没配 Grafana（`系统设置 › 基础配置` 里的 `grafana.enabled` / `grafana.url`）时，
 * 这里一律返回 `null`，调用方**降级**为自带的统计块——不会出现空 iframe。</p>
 */
export interface GrafanaConfig {
  enabled: boolean
  /** Grafana 基址（已去掉末尾斜杠） */
  url: string
  /** 看板 uid（默认 `hermitix-orbit-overview`，见仓库 `deploy/observability/grafana/dashboards/`） */
  dashboard: string
  /**
   * 两张看板的 uid（平台运营 ≠ 测试执行，见 `SystemRoutes.grafana()`）：
   * `platform` = 平台运营（用户 / 项目 / 资源 / 活跃）、`execution` = 测试执行（执行概览 / 记录详情 / 实时流）。
   * 缺省（旧后端）时一律落回 {@link dashboard}。
   */
  dashboards?: { platform?: string; execution?: string }
  /** 面板名 → 面板 id（id 与随仓库提供的看板 JSON 一一对应） */
  panels: Record<string, number>
}

/** 取 Grafana 配置；未启用或拉不到返回 `null`。 */
export function useGrafanaConfig(http: { get<T>(url: string): Promise<T> }): GrafanaConfig | null {
  const [config, setConfig] = useState<GrafanaConfig | null>(null)
  useEffect(() => {
    http
      .get<GrafanaConfig>('/api/v1/system/grafana')
      .then((value) => setConfig(value && value.enabled ? value : null))
      .catch(() => setConfig(null))
  }, [http])
  return config
}

/**
 * 单面板地址：`d-solo` = 只画这一块；`kiosk=1` = 去掉 Grafana 的导航外壳（大幅精简界面、也就去掉了
 * Explore 等入口）；`hideLogo=true` = 去掉嵌入面板底部的「Powered by Grafana」品牌角标；`var-*` = 模板变量。
 *
 * <p>三者叠加：**平台对用户不暴露 Grafana 品牌，也不给导航 / Explore**——嵌进来就是一块干净的图。</p>
 */
export function soloUrl(config: GrafanaConfig, panelId: number, vars?: Record<string, string | number>,
                        dashboard?: string): string {
  const query = new URLSearchParams({ orgId: '1', panelId: String(panelId), kiosk: '1', hideLogo: 'true' })
  Object.entries(vars ?? {}).forEach(([key, value]) => query.append(`var-${key}`, String(value)))
  return `${config.url}/d-solo/${dashboard ?? config.dashboard}?${query.toString()}`
}

/** 嵌一块 Grafana 面板（未配置 Grafana 时调用方应自己降级，别调用它）。 */
export function GrafanaPanel({ config, panel, vars, height = 300, dashboard }: {
  config: GrafanaConfig
  /** 面板名（见 {@link GrafanaConfig.panels}），没登记就什么都不渲染 */
  panel: string
  /** 模板变量（如 `{ execution: 12 }`） */
  vars?: Record<string, string | number>
  height?: number
  /** 看板 uid：不传用 {@link GrafanaConfig.dashboard}；跨看板嵌（如首页嵌平台运营看板）时传 */
  dashboard?: string
}) {
  const panelId = config.panels?.[panel]
  // 面板地址（看板 / 变量）变了就重挂 iframe，并把「已就绪」重置——重新盖一层占位
  const frameKey = `${dashboard ?? config.dashboard}-${panel}-${JSON.stringify(vars ?? {})}`
  const containerRef = useRef<HTMLDivElement>(null)
  // **懒加载**：一块 Grafana 面板 = 一次 Grafana 应用启动（它的前端包不小）；页面上一堆面板时，
  // 只在**滚到附近**才挂 iframe，首屏不被下面几块拖慢。
  const [inView, setInView] = useState(false)
  const [ready, setReady] = useState(false)
  useEffect(() => { setReady(false) }, [frameKey])
  useEffect(() => {
    const element = containerRef.current
    if (!element || inView) {
      return
    }
    const observer = new IntersectionObserver((entries) => {
      if (entries.some((entry) => entry.isIntersecting)) {
        setInView(true)
        observer.disconnect()
      }
    }, { rootMargin: '200px' })
    observer.observe(element)
    return () => observer.disconnect()
  }, [inView])
  if (panelId === undefined) {
    return null
  }
  return (
    <div
      ref={containerRef}
      style={{
        position: 'relative', width: '100%', height, border: '1px solid #f0f0f0',
        borderRadius: 8, overflow: 'hidden', background: '#fafafa',
      }}
    >
      {inView && (
        <iframe
          key={frameKey}
          src={soloUrl(config, panelId, vars, dashboard)}
          title={panel}
          // 页加载完时 Grafana 往往**还在画它的启动页（带 Grafana 图标）**；再等一小段等它画出面板，
          // 这段期间用占位块盖住——**不暴露 Grafana 的加载图标**
          onLoad={() => window.setTimeout(() => setReady(true), 500)}
          style={{ width: '100%', height: '100%', border: 0, display: 'block' }}
        />
      )}
      {!ready && (
        <div style={{
          position: 'absolute', inset: 0, display: 'flex', alignItems: 'center', justifyContent: 'center',
          background: '#fafafa',
        }}>
          <Skeleton active paragraph={{ rows: 4 }} style={{ width: '92%' }} />
        </div>
      )}
    </div>
  )
}

/**
 * 一整块「数据看板」卡片：按给定的面板清单铺开；未配置 Grafana 时显示一条说明
 * （管理员能据此知道去哪开），**不显示空 iframe**。
 */
export function GrafanaBoardCard({ config, panels, vars, note, dashboard, title }: {
  config: GrafanaConfig | null
  panels: { panel: string, title: string, height?: number }[]
  vars?: Record<string, string | number>
  /** 未配置时的提示语（默认面向管理员） */
  note?: string
  /** 看板 uid：不传用 {@link GrafanaConfig.dashboard}（测试执行看板） */
  dashboard?: string
  /** 卡片标题（默认「数据看板」；分卡展示时给「平台运营」「测试执行」等） */
  title?: string
}) {
  return (
    <Card size="small" title={title ?? '数据看板'}>
      {config === null ? (
        <Empty
          image={Empty.PRESENTED_IMAGE_SIMPLE}
          description={<Typography.Text type="secondary">
            {note ?? '未配置数据看板：到「系统设置 › 基础配置」填写 Grafana 地址并打开开关（随仓库 deploy/observability 可一键起）'}
          </Typography.Text>}
        />
      ) : (
        // **一屏一块**：面板**竖排**、各占一整行——并排会把图表挤扁（图例/坐标轴塞不下）。
        // 逐块加高、留足纵向间距，读图更从容；调用方仍可用 height 覆盖单块高度。
        <div style={{ display: 'flex', flexDirection: 'column', gap: 20 }}>
          {panels.map((item) => (
            <GrafanaPanel key={item.panel} config={config} panel={item.panel} vars={vars}
              height={item.height ?? 300} dashboard={dashboard} />
          ))}
        </div>
      )}
    </Card>
  )
}

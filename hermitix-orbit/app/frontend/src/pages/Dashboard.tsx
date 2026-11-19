import { useEffect, useState } from 'react'
import { Button, Card, Col, Empty, Modal, Row, Space, Spin, Steps, Tag, Typography } from 'antd'
import { AppstoreOutlined, RightOutlined } from '@ant-design/icons'
import { useNavigate } from 'react-router-dom'
import { http } from '../api/http'
import { useAuth } from '../auth/AuthContext'
import { usePluginShell } from '../plugin/PluginShellContext'
import { useProject } from '../project/ProjectContext'
import type { SystemInfo } from '../api/types'
import { DashboardReports } from '@hermitix-orbit/plugin-ui'
import type { DashboardWidget } from '@hermitix-orbit/plugin-ui'

/** 「项目流程」卡的阶段行（`GET /api/v1/projects/{slug}/process-overview`，S-114 P1）。 */
interface PhaseRow {
  id: number
  name: string
  status: string
  orderIndex: number
  plannedStart?: string | null
  plannedEnd?: string | null
  owner?: string | null
}

/** 阶段状态 → 中文（与 project-board 的 `PhaseSupport.STATUSES` 一致）。 */
const PHASE_STATUS_LABEL: Record<string, string> = {
  PENDING: '未开始',
  ACTIVE: '进行中',
  DONE: '已完成',
  SKIPPED: '已跳过',
}

/** 阶段状态 → antd `Steps` 的条目态（SKIPPED 无对应态，按「未开始」呈现）。 */
const PHASE_STEP_STATUS: Record<string, 'finish' | 'process' | 'wait'> = {
  PENDING: 'wait',
  ACTIVE: 'process',
  DONE: 'finish',
  SKIPPED: 'wait',
}

/**
 * 首页。
 *
 * <p>宿主的**内置页面**：不依赖任何插件即可渲染，作为登录后的落地页（点 Logo 也回到这里）。</p>
 *
 * <p>内容：**数据看板**（平台自绘的原生报表，维度由内核 + 各插件贡献，见 `GET /api/v1/system/dashboard`）、
 * 系统状态、功能模块入口（按权限过滤的插件页面）、我的账号。一个插件都没有时不是空白——
 * 系统状态照常，功能模块区给出**下一步该做什么**的引导（区分管理员与普通用户）。</p>
 */
export default function Dashboard() {
  const { user, hasPermission, isAdmin } = useAuth()
  const navigate = useNavigate()
  const { frontends, loaded } = usePluginShell()
  const { current } = useProject()
  const [info, setInfo] = useState<SystemInfo | null>(null)
  /** 数据看板：内核 + 各插件贡献的报表小组件（原生自绘，不再内嵌 Grafana） */
  const [widgets, setWidgets] = useState<DashboardWidget[]>([])
  /** 项目健康：按当前项目聚合的插件小组件（S-143） */
  const [projectWidgets, setProjectWidgets] = useState<DashboardWidget[]>([])
  const [widgetsLoading, setWidgetsLoading] = useState(false)
  /** 首页欢迎语（基础配置；留空用内置文案） */
  const [welcome, setWelcome] = useState('')
  /** 「项目流程」卡（S-114 P1）：当前项目的阶段横条 */
  const [phases, setPhases] = useState<PhaseRow[]>([])
  const [phasesLoading, setPhasesLoading] = useState(false)
  /** 是否显示「项目流程」卡（基础配置 `home.process.enabled`；默认显示） */
  const [showProcess, setShowProcess] = useState(true)
  /** 「了解插件包格式」弹窗（零插件首启引导用，不跳外部文档） */
  const [formatHelpOpen, setFormatHelpOpen] = useState(false)

  useEffect(() => {
    // 系统状态是锦上添花，失败就静默不显示
    http
      .get<SystemInfo>('/api/v1/system/info')
      .then(setInfo)
      .catch(() => setInfo(null))
    http
      .get<Record<string, string>>('/api/v1/system/config')
      .then((config) => {
        setWelcome(config['home.welcome'] ?? '')
        setShowProcess((config['home.process.enabled'] ?? 'true') !== 'false')
      })
      .catch(() => setWelcome(''))
    // 数据看板（原生报表）：拿不到就空着，不影响首页其余部分
    http
      .get<DashboardWidget[]>('/api/v1/system/dashboard')
      .then((value) => setWidgets(value ?? []))
      .catch(() => setWidgets([]))
  }, [])

  // 项目健康（S-143）：按当前项目聚合各插件声明的「项目级看板」小组件。
  //
  // 后端回的是 **{projectId, widgets[]}** 而不是裸数组（见 DashboardRoutes.reportProject）。
  // 曾把它当数组直接用 → `widgets.filter` 在对象上不存在 → 渲染期抛异常、React 卸掉整棵树 →
  // **首页整个白屏**（只有「本地存过工作空间」的用户会命中：干净登录态 current 为 null，走不到这里）。
  useEffect(() => {
    if (!current?.slug) {
      setProjectWidgets([])
      setWidgetsLoading(false)
      return
    }
    setWidgetsLoading(true)
    http
      .get<{ projectId?: number; widgets?: DashboardWidget[] }>(
        `/api/v1/projects/${current.slug}/overview`)
      .then((value) => setProjectWidgets(value?.widgets ?? []))
      .catch(() => setProjectWidgets([]))
      .finally(() => setWidgetsLoading(false))
  }, [current?.slug])

  // 项目流程（S-114 P1）：当前项目的阶段横条。端点由 project-board 插件提供（项目级、不带工作类型），
  // 插件未启用 / 无 `board:view` 时按 404/403 失败——静默隐藏该卡，不影响首页其余部分。
  useEffect(() => {
    if (!current?.slug) {
      setPhases([])
      setPhasesLoading(false)
      return
    }
    setPhasesLoading(true)
    http
      .get<{ projectId?: number; phases?: PhaseRow[] }>(`/api/v1/projects/${current.slug}/process-overview`)
      .then((value) => setPhases(value?.phases ?? []))
      .catch(() => setPhases([]))
      .finally(() => setPhasesLoading(false))
  }, [current?.slug])

  // 「管理阶段 →」的落点：从插件路由表里取 project-board 声明的阶段页（key `pm.phases`），
  // 而不是在宿主里硬写 `/phases`——路径的真源在插件清单，插件不在就没有这个按钮。
  const phasePath = frontends.flatMap((plugin) => plugin.routes).find((route) => route.key === 'pm.phases')?.path

  // 当前用户可访问的功能入口：插件贡献的路由里，权限点已满足的那些
  const entries = frontends.flatMap((plugin) =>
    plugin.routes
      .filter((route) => !route.permission || hasPermission(route.permission))
      // 详情类路由（带 :参数）不是导航入口，首页只列列表页
      .filter((route) => !route.path.includes(':'))
      .map((route) => ({
        key: `${plugin.id}:${route.key}`,
        title: route.title ?? route.path,
        plugin: plugin.name,
        path: route.path,
      })),
  )

  const roles = user?.roleNames ?? user?.roles ?? []

  return (
    <Space orientation="vertical" size={16} style={{ display: 'flex' }}>
      <Card>
        <Typography.Title level={4} style={{ marginBottom: 4 }}>
          欢迎，{user?.nickname ?? user?.username}
        </Typography.Title>
        <Typography.Text type="secondary">{welcome || 'hermitix-orbit 全链路测试平台'}</Typography.Text>
      </Card>

      {/* 数据看板：平台**自绘的原生报表**——维度由内核 + 各插件贡献（`GET /api/v1/system/dashboard`）。
          `stat` 类聚成「平台概览」KPI 磁贴；其余按缺陷分布 / 执行趋势 / 通过率 / 响应时间 / 最近失败 / 活跃用户逐块成卡，
          每块都可在「图 / 表」间切换。 */}
      <DashboardReports widgets={widgets} />

      {/* 项目健康：按当前项目聚合各插件声明的“项目级看板”小组件（S-143）。 */}
      <Card
        title={
          <Space>
            <Typography.Text strong>
              项目健康 · {current?.name ?? '—'}
            </Typography.Text>
            {!current && (
              <Typography.Text type="secondary" style={{ fontSize: 12 }}>
                （请先在右上角选择项目）
              </Typography.Text>
            )}
          </Space>
        }
      >
        {!current ? (
          <Typography.Paragraph type="secondary">
            尚未选择项目，请在右上角工作空间切换器里选择一个项目，即可查看该项目各工作类型的进度与缺陷。
          </Typography.Paragraph>
        ) : (
          <Space orientation="vertical" size={16} style={{ width: '100%' }}>
            {widgetsLoading ? (
              <Spin size="small" />
            ) : projectWidgets.length === 0 ? (
              <Empty
                image={Empty.PRESENTED_IMAGE_SIMPLE}
                description={<Typography.Text type="secondary">该项目暂无看板数据</Typography.Text>}
              />
            ) : (
              <DashboardReports widgets={projectWidgets} />
            )}
          </Space>
        )}
      </Card>

      {/* 项目流程（S-114 P1）：当前项目的**阶段横条**——答「走到哪一步」。
          数据由 project-board 提供（项目级端点），插件不在 / 无权时整卡隐藏。 */}
      {showProcess && current && (
        <Card
          title={
            <Space>
              <Typography.Text strong>项目流程 · {current.name}</Typography.Text>
              {phases.length > 0 && (
                <Tag color="blue">
                  已完成 {phases.filter((phase) => phase.status === 'DONE').length}/{phases.length}
                </Tag>
              )}
            </Space>
          }
          extra={
            phasePath && (
              <Button type="link" onClick={() => navigate(phasePath)}>
                管理阶段
              </Button>
            )
          }
        >
          {phasesLoading ? (
            <Spin size="small" />
          ) : phases.length === 0 ? (
            <Empty
              image={Empty.PRESENTED_IMAGE_SIMPLE}
              description={<Typography.Text type="secondary">还没有阶段——去「项目阶段」建一条流程</Typography.Text>}
            />
          ) : (
            <Steps
              size="small"
              responsive
              items={phases.map((phase) => ({
                title: phase.name,
                status: PHASE_STEP_STATUS[phase.status] ?? 'wait',
                description: PHASE_STATUS_LABEL[phase.status] ?? phase.status,
              }))}
            />
          )}
        </Card>
      )}

      {info && (
        <Card
          title="系统状态"
          extra={
            isAdmin && (
              <Button type="link" onClick={() => navigate('/settings/system')}>
                详情
              </Button>
            )
          }
        >
          <Space size={32} wrap>
            <Typography.Text type="secondary">
              版本 <Typography.Text strong>{info.version}</Typography.Text>
            </Typography.Text>
            <Typography.Text type="secondary">
              数据库 <Typography.Text strong>{info.database}</Typography.Text>
            </Typography.Text>
            <Typography.Text type="secondary">
              插件{' '}
              <Typography.Text strong>
                {info.plugins.enabled} / {info.plugins.total}
              </Typography.Text>
            </Typography.Text>
            <Typography.Text type="secondary">
              Redis <Typography.Text strong>{info.redisEnabled ? '已启用' : '未启用'}</Typography.Text>
            </Typography.Text>
          </Space>
        </Card>
      )}

      <Card
        title={
          <Space>
            <AppstoreOutlined />
            功能模块
          </Space>
        }
      >
        {entries.length > 0 ? (
          <Row gutter={[16, 16]}>
            {entries.map((entry) => (
              <Col key={entry.key} xs={24} sm={12} lg={8} xl={6}>
                <Card hoverable size="small" onClick={() => navigate(entry.path)}>
                  <Space orientation="vertical" size={2} style={{ display: 'flex' }}>
                    <Typography.Text strong>{entry.title}</Typography.Text>
                    <Typography.Text type="secondary" style={{ fontSize: 12 }}>
                      {entry.plugin} <RightOutlined style={{ fontSize: 10 }} />
                    </Typography.Text>
                  </Space>
                </Card>
              </Col>
            ))}
          </Row>
        ) : (
          <Empty
            image={Empty.PRESENTED_IMAGE_SIMPLE}
            description={
              !loaded ? (
                '正在加载功能模块…'
              ) : frontends.length === 0 ? (
                <Space orientation="vertical" size={4}>
                  <Typography.Text>尚未启用任何功能模块</Typography.Text>
                  <Typography.Text type="secondary" style={{ fontSize: 12 }}>
                    {isAdmin
                      ? '平台本身可用。获取业务能力只需三步：① 上传插件包（.zip）② 启用 ③ 刷新后菜单与页面自动出现。'
                      : '当前没有可用的功能模块，请联系管理员启用插件。'}
                  </Typography.Text>
                </Space>
              ) : (
                <Typography.Text type="secondary">没有你有权访问的功能模块</Typography.Text>
              )
            }
          >
            {isAdmin && loaded && frontends.length === 0 && (
              <Space>
                <Button type="primary" onClick={() => navigate('/settings/plugins')}>
                  前往插件管理
                </Button>
                <Button onClick={() => setFormatHelpOpen(true)}>了解插件包格式</Button>
              </Space>
            )}
          </Empty>
        )}
      </Card>

      <Card title="我的账号">
        <Space orientation="vertical" size={8} style={{ display: 'flex' }}>
          <Typography.Text>
            账号：<Typography.Text strong>{user?.username}</Typography.Text>
            {user?.nickname ? `（${user.nickname}）` : ''}
          </Typography.Text>
          <div>
            角色：
            {roles.length > 0 ? (
              <Space size={4} wrap>
                {roles.map((role) => (
                  <Tag key={role} color="blue">
                    {role}
                  </Tag>
                ))}
              </Space>
            ) : (
              <Typography.Text type="secondary">未分配角色</Typography.Text>
            )}
          </div>
          <Typography.Text type="secondary">权限点 {user?.permissions?.length ?? 0} 个</Typography.Text>
        </Space>
      </Card>

      <Modal
        title="插件包格式"
        open={formatHelpOpen}
        onCancel={() => setFormatHelpOpen(false)}
        footer={
          <Button type="primary" onClick={() => setFormatHelpOpen(false)}>
            知道了
          </Button>
        }
      >
        <Typography.Paragraph style={{ marginBottom: 8 }}>
          插件包是一个 <Typography.Text code>.zip</Typography.Text>，<b>根目录即包根</b>：
        </Typography.Paragraph>
        <ul style={{ paddingLeft: 20, margin: 0 }}>
          <li>
            <Typography.Text code>plugin.json</Typography.Text>：清单——id / 名称 / 版本 / 权限点 / 菜单 /
            接口路由 / 前端页面路由 / 建表脚本。
          </li>
          <li>
            按包目录层级的 <Typography.Text code>api/*.groovy</Typography.Text>：后端接口，
            **一个接口一个脚本、一个处理函数**（装载时现场编译，包里不放 .class）。
          </li>
          <li>
            <Typography.Text code>db/</Typography.Text>（可选）：建表脚本（生产用 validate 时校验表结构）。
          </li>
        </ul>
        <Typography.Paragraph type="secondary" style={{ marginTop: 12, marginBottom: 0, fontSize: 12 }}>
          前端页面由插件在自己的 <Typography.Text code>frontend/src/</Typography.Text> 里提供，
          随**宿主统一构建**（不再随插件包分发 web 产物）；插件启用后菜单与页面按清单出现。
        </Typography.Paragraph>
      </Modal>
    </Space>
  )
}

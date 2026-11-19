import { useCallback, useEffect, useMemo, useState } from 'react'
import { Button, Card, Empty, Segmented, Select, Space, Tag, Typography } from 'antd'
import { LeftOutlined, PlusOutlined, RightOutlined, SettingOutlined } from '@ant-design/icons'
import dayjs from 'dayjs'
import { PageTitle, fetchAll } from '@hermitix-orbit/plugin-ui'
import type { PluginPageProps } from '@hermitix-orbit/plugin-ui'
import { CategoryModal, ScheduleEditor, WorkdayModal } from './CalendarModals'
import { holidayOf, lunarCellLabel, lunarMd, solarOfLunar, weekdayRule } from './lunar'

/**
 * 日历（原「日程安排」，路由 `/agenda`）——一个把**测试计划 / 测试场景执行 / 自建日程**合到一处的月历。
 *
 * <p>① **测试计划**（`GET /api/v1/plans` 起止时间）与 **测试场景执行记录**（`GET /api/v1/executions`）
 * 是只读来源，按状态着色；② **自建日程**（`GET /schedules`）可按**分类**与**纬度**（工作 / 个人 / 其他）
 * 两条维度筛选，支持**农历**（按农历月日每年重现）、**纪念日**（按阳历月日每年重现）与**倒数日**；
 * ③ 每个格子显示**农历**、并按**工作日 / 休息日**（节假日数据 + 平台覆盖）标注「休 / 班」。</p>
 *
 * <p>布局可切**月 / 周**（周视图只显示当前一周），星期表头**从周一开始**（`startOf('isoWeek')`）。</p>
 */
interface TestPlan { id: number; name: string; status?: string; startDate?: string; endDate?: string }
interface TestExecution { id: number; scenarioName?: string; status?: string; startTime?: string; createTime?: string }
interface Schedule {
  id: number; title: string; categoryId?: number | null; startDate: string; endDate?: string | null
  lunar?: number; lunarMd?: string | null; countdown?: number; note?: string; color?: string; creator?: string
  annual?: number
}
interface Category { id: number; name: string; color?: string | null; orderIndex?: number }
interface Workday { date: string; kind: string; name?: string }

const PLAN_COLOR: Record<string, string> = { DRAFT: '#bfbfbf', ACTIVE: '#52c41a', PAUSED: '#faad14', ARCHIVED: '#8c8c8c' }
const EXEC_COLOR: Record<string, string> = {
  PENDING: '#8c8c8c', RUNNING: '#1677ff', DONE: '#52c41a', SUCCESS: '#52c41a', FAILED: '#ff4d4f', STOPPED: '#faad14',
}
const CATEGORY_FALLBACK = '#1677ff'
/** 星期表头：**从周一开始**（与 `startOf('isoWeek')` 对齐）。 */
const WEEK = ['一', '二', '三', '四', '五', '六', '日']
const CELL_HEIGHT = 118
const MAX_PER_DAY = 5
const UNSORTED = 'none'

/** 某天的最终工作日判定：平台覆盖 > 内置节假日数据 > 周末规则。 */
function resolveWorkday(
  date: dayjs.Dayjs, overrides: Map<string, Workday>,
): { workday: boolean; label: string; name?: string } {
  const key = date.format('YYYY-MM-DD')
  const override = overrides.get(key)
  if (override && override.kind !== '') {
    return { workday: override.kind === 'WORKDAY', label: override.kind === 'WORKDAY' ? '班' : '休', name: override.name }
  }
  const holiday = holidayOf(date)
  if (holiday) {
    return { workday: holiday.work, label: holiday.work ? '班' : '休', name: holiday.name }
  }
  const work = weekdayRule(date)
  return { workday: work, label: work ? '' : '休' }
}

/** 当周**周一**（不依赖 dayjs 的 isoWeek 插件；`day()`：0 = 周日）。 */
function mondayOf(date: dayjs.Dayjs): dayjs.Dayjs {
  const dow = date.day()
  return date.add(dow === 0 ? -6 : 1 - dow, 'day').startOf('day')
}

export default function CalendarView({ http, navigate, hasPermission }: PluginPageProps) {
  const canManage = hasPermission('schedule:manage')   // 分类 / 工作日（字典管理）仍用模块级
  const canCreate = hasPermission('schedule:create')
  const canEdit = hasPermission('schedule:edit')
  const canWrite = canCreate || canEdit               // 能否打开日程编辑器（新建 / 编辑）
  const [month, setMonth] = useState(dayjs().startOf('month'))
  const [layout, setLayout] = useState<'MONTH' | 'WEEK'>('MONTH')
  const [plans, setPlans] = useState<TestPlan[]>([])
  const [executions, setExecutions] = useState<TestExecution[]>([])
  const [schedules, setSchedules] = useState<Schedule[]>([])
  const [categories, setCategories] = useState<Category[]>([])
  const [workdays, setWorkdays] = useState<Workday[]>([])
  const [categoryFilter, setCategoryFilter] = useState<string[]>([])
  const [loading, setLoading] = useState(false)
  const [editing, setEditing] = useState<Schedule | null>(null)
  const [editorOpen, setEditorOpen] = useState(false)
  const [categoryOpen, setCategoryOpen] = useState(false)
  const [workdayOpen, setWorkdayOpen] = useState(false)

  const load = useCallback(async () => {
    setLoading(true)
    try {
      // 日历要**全部**计划项：经 fetchAll 逐页取（服务端每页钳到 100，直接发大 pageSize 会静默丢）
      const [planRows, execs, scheds, cats, days] = await Promise.all([
        fetchAll<TestPlan>(http, '/api/v1/plans').catch(() => [] as TestPlan[]),
        http.get<TestExecution[]>('/api/v1/executions').catch(() => [] as TestExecution[]),
        http.get<Schedule[]>('/api/v1/schedules').catch(() => [] as Schedule[]),
        http.get<Category[]>('/api/v1/schedule-categories').catch(() => [] as Category[]),
        http.get<Workday[]>('/api/v1/workdays').catch(() => [] as Workday[]),
      ])
      setPlans(planRows ?? [])
      setExecutions(execs ?? [])
      setSchedules(scheds ?? [])
      setCategories(cats ?? [])
      setWorkdays(days ?? [])
    } finally {
      setLoading(false)
    }
  }, [http])

  useEffect(() => { void load() }, [load])

  const categoryColor = useMemo(() => {
    const map = new Map<number, string>()
    for (const category of categories) {
      map.set(category.id, category.color || CATEGORY_FALLBACK)
    }
    return map
  }, [categories])

  const workdayMap = useMemo(() => new Map(workdays.map((row) => [row.date, row])), [workdays])

  /** 筛选：**分类**（空 = 全显示，`UNSORTED` 代表「未分类」）。原先的「纬度」筛选已并入分类。 */
  const visibleSchedules = useMemo(() => schedules.filter((row) => {
    if (categoryFilter.length === 0) {
      return true
    }
    const token = row.categoryId == null ? UNSORTED : String(row.categoryId)
    return categoryFilter.includes(token)
  }), [schedules, categoryFilter])

  const plansByDay = useMemo(() => {
    const map = new Map<string, TestPlan[]>()
    for (const plan of plans) {
      if (!plan.startDate || !plan.endDate) { continue }
      let cursor = dayjs(plan.startDate)
      const end = dayjs(plan.endDate)
      let guard = 0
      while (!cursor.isAfter(end, 'day') && guard < 400) {
        const key = cursor.format('YYYY-MM-DD')
        map.set(key, [...(map.get(key) ?? []), plan])
        cursor = cursor.add(1, 'day')
        guard++
      }
    }
    return map
  }, [plans])

  const execsByDay = useMemo(() => {
    const map = new Map<string, TestExecution[]>()
    for (const exec of executions) {
      const when = exec.startTime || exec.createTime
      if (!when) { continue }
      const key = dayjs(when).format('YYYY-MM-DD')
      map.set(key, [...(map.get(key) ?? []), exec])
    }
    return map
  }, [executions])

  /** 网格天数：**周视图** 7 格（本周，周一~周日）；**月视图** 6×7 格（从含当月 1 号的那一周起）。 */
  const cells = useMemo(() => {
    if (layout === 'WEEK') {
      const start = mondayOf(month)
      return Array.from({ length: 7 }, (_, i) => start.add(i, 'day'))
    }
    const start = mondayOf(month.startOf('month'))
    return Array.from({ length: 42 }, (_, i) => start.add(i, 'day'))
  }, [month, layout])

  /** 逐格算出当天要显示的日程（阳历按 startDate~endDate；农历按 lunar_md；**纪念日按阳历月日**每年重现）。 */
  const schedulesByDay = useMemo(() => {
    const map = new Map<string, Schedule[]>()
    const solar: Schedule[] = []
    const lunar: Schedule[] = []
    const annual: Schedule[] = []
    for (const row of visibleSchedules) {
      (row.lunar ? lunar : row.annual ? annual : solar).push(row)
    }
    for (const day of cells) {
      const key = day.format('YYYY-MM-DD')
      const matches: Schedule[] = []
      for (const row of solar) {
        const start = dayjs(row.startDate)
        const end = row.endDate ? dayjs(row.endDate) : start
        if (!day.isBefore(start, 'day') && !day.isAfter(end, 'day')) {
          matches.push(row)
        }
      }
      const dayLunar = lunarMd(day)
      for (const row of lunar) {
        if (row.lunarMd && row.lunarMd === dayLunar) {
          matches.push(row)
        }
      }
      const dayMd = day.format('MM-DD')
      for (const row of annual) {
        if (dayjs(row.startDate).format('MM-DD') === dayMd) {
          matches.push(row)
        }
      }
      if (matches.length > 0) {
        map.set(key, matches)
      }
    }
    return map
  }, [visibleSchedules, cells])

  /** 倒数日：算每个 countdown 日程距离「下一次发生」还有几天（农历按农历月日、纪念日按阳历月日推到当年 / 次年）。 */
  const countdowns = useMemo(() => {
    const today = dayjs().startOf('day')
    const rows: { schedule: Schedule; date: string; days: number }[] = []
    for (const row of schedules.filter((item) => item.countdown)) {
      let target = dayjs(row.startDate).startOf('day')
      if (row.lunar && row.lunarMd) {
        let next = solarOfLunar(today.year(), row.lunarMd)
        if (!next || dayjs(next).isBefore(today, 'day')) {
          next = solarOfLunar(today.year() + 1, row.lunarMd)
        }
        if (next) { target = dayjs(next) }
      } else if (row.annual) {
        const md = dayjs(row.startDate).format('MM-DD')
        let next = dayjs(`${today.year()}-${md}`)
        if (next.isBefore(today, 'day')) {
          next = dayjs(`${today.year() + 1}-${md}`)
        }
        target = next
      }
      rows.push({ schedule: row, date: target.format('YYYY-MM-DD'), days: target.diff(today, 'day') })
    }
    return rows.sort((a, b) => a.days - b.days)
  }, [schedules])

  function openEditor(row?: Schedule, date?: dayjs.Dayjs) {
    setEditing(row ?? ({ title: '', startDate: (date ?? dayjs()).format('YYYY-MM-DD'), lunar: 0, countdown: 0, annual: 0 } as Schedule))
    setEditorOpen(true)
  }

  const filterOptions = [
    { value: UNSORTED, label: '未分类' },
    ...categories.map((category) => ({ value: String(category.id), label: category.name })),
  ]

  // 翻页粒度随布局切换（周视图按周、月视图按月）；表头文案对应给出周区间 / 年月。
  const weekStart = mondayOf(month)
  const go = (delta: number) => setMonth(month.add(delta, layout === 'WEEK' ? 'week' : 'month'))
  const headerLabel = layout === 'WEEK'
    ? `${weekStart.format('YYYY 年 MM 月 DD 日')} ~ ${weekStart.add(6, 'day').format('MM 月 DD 日')}`
    : month.format('YYYY 年 MM 月')

  return (
    <Card
      size="small"
      title={<PageTitle text="日历" topic="pm.agenda" />}
      loading={loading}
      extra={(
        <Space wrap>
          <Segmented<string>
            value={layout} onChange={(value) => setLayout(value as 'MONTH' | 'WEEK')}
            options={[{ label: '月', value: 'MONTH' }, { label: '周', value: 'WEEK' }]}
          />
          <Select
            mode="multiple" allowClear style={{ minWidth: 200 }} maxTagCount="responsive"
            placeholder="按分类筛选" value={categoryFilter} onChange={setCategoryFilter} options={filterOptions}
          />
          <Button size="small" icon={<LeftOutlined />} onClick={() => go(-1)} />
          <Button size="small" onClick={() => setMonth(layout === 'WEEK' ? mondayOf(dayjs()) : dayjs().startOf('month'))}>今天</Button>
          <Button size="small" icon={<RightOutlined />} onClick={() => go(1)} />
          <Typography.Text strong>{headerLabel}</Typography.Text>
          {canManage && <Button size="small" icon={<SettingOutlined />} onClick={() => setCategoryOpen(true)}>分类</Button>}
          {canManage && <Button size="small" icon={<SettingOutlined />} onClick={() => setWorkdayOpen(true)}>工作日</Button>}
          {canCreate && <Button size="small" type="primary" icon={<PlusOutlined />} onClick={() => openEditor()}>新建日程</Button>}
        </Space>
      )}
    >
      {countdowns.length > 0 && (
        <Space wrap size={8} style={{ marginBottom: 10 }}>
          <Typography.Text type="secondary">倒数日：</Typography.Text>
          {countdowns.map(({ schedule, date, days }) => (
            <Tag
              key={schedule.id} color={days < 0 ? 'default' : days <= 3 ? 'red' : 'blue'} style={{ cursor: 'pointer' }}
              onClick={() => canWrite && openEditor(schedule)}
            >
              {schedule.title} · {date} · {days < 0 ? `已过 ${-days} 天` : days === 0 ? '就是今天' : `还有 ${days} 天`}
            </Tag>
          ))}
        </Space>
      )}

      <div data-calendar="1" style={{ display: 'grid', gridTemplateColumns: 'repeat(7, 1fr)', border: '1px solid #f0f0f0', borderRight: 'none', borderBottom: 'none' }}>
        {WEEK.map((label) => (
          <div key={label} style={{ padding: '6px 8px', textAlign: 'center', fontWeight: 600, background: '#fafafa', borderRight: '1px solid #f0f0f0', borderBottom: '1px solid #f0f0f0' }}>
            {label}
          </div>
        ))}
        {cells.map((day) => {
          const key = day.format('YYYY-MM-DD')
          const inMonth = day.isSame(month, 'month')
          const today = day.isSame(dayjs(), 'day')
          const work = resolveWorkday(day, workdayMap)
          const dayPlans = plansByDay.get(key) ?? []
          const dayExecs = execsByDay.get(key) ?? []
          const daySchedules = schedulesByDay.get(key) ?? []
          const total = dayPlans.length + dayExecs.length + daySchedules.length
          return (
            <div
              key={key}
              style={{ minHeight: CELL_HEIGHT, padding: 6, borderRight: '1px solid #f0f0f0', borderBottom: '1px solid #f0f0f0', background: inMonth ? (work.workday ? '#fff' : '#fbfbfb') : '#fafafa' }}
              onDoubleClick={() => canWrite && openEditor(undefined, day)}
            >
              <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'baseline', marginBottom: 2 }}>
                <span style={{ fontSize: 12, color: today ? '#1677ff' : inMonth ? '#333' : '#bbb', fontWeight: today ? 700 : 400 }}>
                  {today ? `${day.date()} · 今天` : day.date()}
                </span>
                <span style={{ fontSize: 11, color: work.workday ? '#8c8c8c' : '#fa8c16' }} title={work.name}>
                  {lunarCellLabel(day)}{work.label ? ` · ${work.label}` : ''}
                </span>
              </div>
              <Space orientation="vertical" size={2} style={{ display: 'flex' }}>
                {daySchedules.slice(0, MAX_PER_DAY).map((row) => (
                  <div
                    key={`sched-${row.id}`}
                    onClick={() => canWrite && openEditor(row)}
                    title={`日程：${row.title}${row.lunar ? '（农历）' : row.annual ? '（纪念日）' : ''}${row.note ? `\n${row.note}` : ''}`}
                    style={{
                      cursor: canWrite ? 'pointer' : 'default', fontSize: 12, padding: '1px 4px', borderRadius: 3, color: '#fff',
                      background: row.color || (row.categoryId != null ? categoryColor.get(row.categoryId) : CATEGORY_FALLBACK) || CATEGORY_FALLBACK,
                      overflow: 'hidden', textOverflow: 'ellipsis', whiteSpace: 'nowrap',
                    }}
                  >
                    {row.lunar ? '🌙 ' : row.annual ? '⭐ ' : ''}{row.title}
                  </div>
                ))}
                {dayPlans.slice(0, Math.max(0, MAX_PER_DAY - daySchedules.length)).map((plan) => (
                  <div
                    key={`plan-${plan.id}`} onClick={() => navigate(`/plans/${plan.id}`)} title={`测试计划：${plan.name}`}
                    style={{ cursor: 'pointer', fontSize: 12, padding: '1px 4px', borderRadius: 3, color: '#fff', background: PLAN_COLOR[plan.status ?? ''] ?? '#1677ff', overflow: 'hidden', textOverflow: 'ellipsis', whiteSpace: 'nowrap' }}
                  >
                    {plan.name}
                  </div>
                ))}
                {dayExecs.slice(0, Math.max(0, MAX_PER_DAY - daySchedules.length - dayPlans.length)).map((exec) => (
                  <div
                    key={`exec-${exec.id}`} onClick={() => navigate(`/perf/records/${exec.id}`)}
                    title={`测试场景执行：${exec.scenarioName ?? '#' + exec.id}（${exec.status ?? ''}）`}
                    style={{ cursor: 'pointer', fontSize: 12, padding: '1px 4px', borderRadius: 3, color: '#fff', background: EXEC_COLOR[exec.status ?? ''] ?? '#722ed1', overflow: 'hidden', textOverflow: 'ellipsis', whiteSpace: 'nowrap' }}
                  >
                    ▶ {exec.scenarioName ?? `执行 #${exec.id}`}
                  </div>
                ))}
                {total > MAX_PER_DAY && <Typography.Text type="secondary" style={{ fontSize: 11 }}>+{total - MAX_PER_DAY}</Typography.Text>}
              </Space>
            </div>
          )
        })}
      </div>
      {plans.length === 0 && executions.length === 0 && schedules.length === 0 && (
        <Empty image={Empty.PRESENTED_IMAGE_SIMPLE} description="还没有测试计划、执行记录或日程" style={{ marginTop: 16 }} />
      )}

      {editorOpen && (
        <ScheduleEditor
          http={http} open categories={categories} schedule={editing} canManage={canWrite}
          onClose={() => setEditorOpen(false)} onSaved={() => { setEditorOpen(false); void load() }}
        />
      )}
      {categoryOpen && (
        <CategoryModal
          http={http} open categories={categories}
          onClose={() => setCategoryOpen(false)} onSaved={() => void load()}
        />
      )}
      {workdayOpen && (
        <WorkdayModal
          http={http} open workdays={workdays}
          onClose={() => setWorkdayOpen(false)} onSaved={() => void load()}
        />
      )}
    </Card>
  )
}

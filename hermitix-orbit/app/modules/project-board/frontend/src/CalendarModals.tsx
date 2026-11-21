import { useState } from 'react'
import {
  Button, DatePicker, Input, Modal, Popconfirm, Segmented, Select, Space, Switch, Tag, Typography, message,
} from 'antd'
import { DeleteOutlined, PlusOutlined } from '@ant-design/icons'
import dayjs from 'dayjs'
import { MarkdownEditor, showError } from '@hermitix-orbit/plugin-ui'
import type { PluginPageProps } from '@hermitix-orbit/plugin-ui'
import { holidayOf, solarOfLunar } from './lunar'

/** 日历相关的三个弹窗：新建/编辑日程、日程分类管理、工作日设置。 */

interface Category { id: number; name: string; color?: string | null; orderIndex?: number }
interface Workday { date: string; kind: string; name?: string }
interface ScheduleDraft {
  id?: number; title?: string; categoryId?: number | null; startDate?: string; endDate?: string | null
  lunar?: number; lunarMd?: string | null; countdown?: number; note?: string; color?: string
  annual?: number
}

type ScheduleMode = 'SOLAR' | 'LUNAR' | 'ANNIVERSARY'

const LUNAR_MONTH_CN = ['正', '二', '三', '四', '五', '六', '七', '八', '九', '十', '冬', '腊']
const LUNAR_DAY_CN = [
  '初一', '初二', '初三', '初四', '初五', '初六', '初七', '初八', '初九', '初十',
  '十一', '十二', '十三', '十四', '十五', '十六', '十七', '十八', '十九', '二十',
  '廿一', '廿二', '廿三', '廿四', '廿五', '廿六', '廿七', '廿八', '廿九', '三十',
]
const pad = (n: number) => String(n).padStart(2, '0')

/** 日程新建 / 编辑弹窗：标题、分类（原先的「纬度」已并入分类）、日期（阳历 / 农历 / 纪念日）、倒数日、备注、颜色。 */
export function ScheduleEditor({ http, open, categories, schedule, canManage, onClose, onSaved }: {
  http: PluginPageProps['http']; open: boolean; categories: Category[]; schedule: ScheduleDraft | null
  canManage: boolean; onClose: () => void; onSaved: () => void
}) {
  const draft = schedule ?? {}
  const initialLunar = /^(\d{1,2})-(\d{1,2})$/.exec(draft.lunarMd ?? '')
  const [title, setTitle] = useState(draft.title ?? '')
  const [categoryId, setCategoryId] = useState<number | null>(draft.categoryId ?? null)
  const [mode, setMode] = useState<ScheduleMode>(
    draft.lunar ? 'LUNAR' : draft.annual ? 'ANNIVERSARY' : 'SOLAR')
  const [startDate, setStartDate] = useState<dayjs.Dayjs>(draft.startDate ? dayjs(draft.startDate) : dayjs())
  const [endDate, setEndDate] = useState<dayjs.Dayjs | null>(draft.endDate ? dayjs(draft.endDate) : null)
  const [lunarMonth, setLunarMonth] = useState(initialLunar ? Number(initialLunar[1]) : Number(dayjs().month()) + 1)
  const [lunarDay, setLunarDay] = useState(initialLunar ? Number(initialLunar[2]) : dayjs().date())
  const [countdown, setCountdown] = useState(Boolean(draft.countdown))
  const [note, setNote] = useState(draft.note ?? '')
  const [color, setColor] = useState(draft.color ?? '')
  const [saving, setSaving] = useState(false)

  async function submit() {
    if (!title.trim()) {
      message.error('请填写标题')
      return
    }
    const lunarMd = `${pad(lunarMonth)}-${pad(lunarDay)}`
    const payload = {
      title: title.trim(),
      categoryId,
      note: note.trim() || null,
      color: color || null,
      countdown,
      lunar: mode === 'LUNAR',
      lunarMd: mode === 'LUNAR' ? lunarMd : null,
      annual: mode === 'ANNIVERSARY',
      startDate: mode === 'LUNAR'
        ? (solarOfLunar(dayjs().year(), lunarMd) ?? dayjs().format('YYYY-MM-DD'))
        : (mode === 'ANNIVERSARY'
          ? startDate.year(dayjs().year()).format('YYYY-MM-DD')
          : startDate.format('YYYY-MM-DD')),
      endDate: mode === 'SOLAR' && endDate ? endDate.format('YYYY-MM-DD') : null,
    }
    setSaving(true)
    try {
      if (draft.id) {
        await http.put(`/api/v1/schedules/${draft.id}`, payload)
      } else {
        await http.post('/api/v1/schedules', payload)
      }
      message.success('已保存')
      onSaved()
    } catch (cause) {
      showError(cause)
    } finally {
      setSaving(false)
    }
  }

  return (
    <Modal
      title={draft.id ? '编辑日程' : '新建日程'} open={open} onCancel={onClose} onOk={() => void submit()}
      confirmLoading={saving} width={640} destroyOnHidden okButtonProps={{ disabled: !canManage }}
    >
      <Space orientation="vertical" size={10} style={{ display: 'flex' }}>
        <Input placeholder="日程标题" value={title} onChange={(event) => setTitle(event.target.value)} maxLength={255} />
        <Space size={10} style={{ display: 'flex' }}>
          <Select
            allowClear style={{ flex: 1 }} placeholder="分类" value={categoryId ?? undefined}
            onChange={(value) => setCategoryId(value ?? null)}
            options={categories.map((category) => ({ value: category.id, label: category.name }))}
          />
          <input type="color" value={color || '#1677ff'} onChange={(event) => setColor(event.target.value)} title="颜色"
            style={{ width: 40, height: 32, border: '1px solid #d9d9d9', borderRadius: 6, background: 'none', cursor: 'pointer' }} />
        </Space>
        <Space size={10}>
          <Typography.Text type="secondary">日历</Typography.Text>
          <Segmented<string>
            value={mode} onChange={(value) => setMode(value as ScheduleMode)}
            options={[
              { label: '阳历', value: 'SOLAR' },
              { label: '农历', value: 'LUNAR' },
              { label: '纪念日', value: 'ANNIVERSARY' },
            ]}
          />
        </Space>
        {mode === 'SOLAR' && (
          <Space size={10} style={{ display: 'flex' }}>
            <DatePicker value={startDate} onChange={(value) => value && setStartDate(value)} style={{ width: 180 }} placeholder="开始日期" />
            <Typography.Text type="secondary">~</Typography.Text>
            <DatePicker value={endDate} onChange={setEndDate} style={{ width: 180 }} placeholder="结束日期（可选）" />
          </Space>
        )}
        {mode === 'ANNIVERSARY' && (
          <Space size={10}>
            <DatePicker value={startDate} onChange={(value) => value && setStartDate(value)} style={{ width: 180 }} placeholder="日期" />
            <Typography.Text type="secondary">纪念日——按阳历月日每年重现（年份不参与匹配）</Typography.Text>
          </Space>
        )}
        {mode === 'LUNAR' && (
          <Space size={10}>
            <Select
              style={{ width: 120 }} value={lunarMonth} onChange={setLunarMonth}
              options={LUNAR_MONTH_CN.map((label, index) => ({ value: index + 1, label: `${label}月` }))}
            />
            <Select
              style={{ width: 120 }} value={lunarDay} onChange={setLunarDay}
              options={LUNAR_DAY_CN.map((label, index) => ({ value: index + 1, label }))}
            />
            <Typography.Text type="secondary">农历月日——每年落到对应阳历日（如农历生日）</Typography.Text>
          </Space>
        )}
        <Space size={10}>
          <Switch checked={countdown} onChange={setCountdown} />
          <Typography.Text>设为倒数日（顶部显示「还有 N 天」）</Typography.Text>
        </Space>
        <MarkdownEditor value={note} onChange={setNote} height={240} minHeight={200} />
      </Space>
    </Modal>
  )
}

/** 日程分类管理：新增 / 改名 / 改色 / 删除（删除后引用它的日程回到「未分类」）。 */
export function CategoryModal({ http, open, categories, onClose, onSaved }: {
  http: PluginPageProps['http']; open: boolean; categories: Category[]; onClose: () => void; onSaved: () => void
}) {
  const [name, setName] = useState('')
  const [color, setColor] = useState('#1677ff')
  const [busy, setBusy] = useState(false)

  async function add() {
    if (!name.trim()) { return }
    setBusy(true)
    try {
      await http.post('/api/v1/schedule-categories', { name: name.trim(), color })
      setName('')
      onSaved()
    } catch (cause) {
      showError(cause)
    } finally {
      setBusy(false)
    }
  }

  async function save(category: Category, patch: Partial<Category>) {
    try {
      await http.put(`/api/v1/schedule-categories/${category.id}`, {
        name: patch.name ?? category.name, color: patch.color ?? category.color, orderIndex: category.orderIndex ?? 0,
      })
      onSaved()
    } catch (cause) {
      showError(cause)
    }
  }

  async function remove(category: Category) {
    try {
      await http.del(`/api/v1/schedule-categories/${category.id}`)
      onSaved()
    } catch (cause) {
      showError(cause)
    }
  }

  return (
    <Modal title="日程分类" open={open} onCancel={onClose} footer={null} width={560} destroyOnHidden>
      <Space orientation="vertical" size={8} style={{ display: 'flex' }}>
        {categories.map((category) => (
          <Space key={category.id} size={8}>
            <input type="color" defaultValue={category.color || '#1677ff'} onBlur={(event) => void save(category, { color: event.target.value })}
              style={{ width: 36, height: 30, border: '1px solid #d9d9d9', borderRadius: 6, background: 'none', cursor: 'pointer' }} />
            <Input defaultValue={category.name} style={{ width: 240 }}
              onBlur={(event) => { if (event.target.value.trim() && event.target.value !== category.name) void save(category, { name: event.target.value.trim() }) }} />
            <Popconfirm title={`删除分类「${category.name}」？`} onConfirm={() => void remove(category)}>
              <Button type="text" danger icon={<DeleteOutlined />} />
            </Popconfirm>
          </Space>
        ))}
        <Space size={8} style={{ marginTop: 4 }}>
          <input type="color" value={color} onChange={(event) => setColor(event.target.value)}
            style={{ width: 36, height: 30, border: '1px solid #d9d9d9', borderRadius: 6, background: 'none', cursor: 'pointer' }} />
          <Input placeholder="新分类名称" value={name} onChange={(event) => setName(event.target.value)} style={{ width: 240 }}
            onPressEnter={() => void add()} />
          <Button type="primary" icon={<PlusOutlined />} loading={busy} onClick={() => void add()}>新增</Button>
        </Space>
      </Space>
    </Modal>
  )
}

/** 工作日设置：维护「法定节假日 / 调休补班」覆盖（平台级，不按项目分）。默认规则 + 内置节假日数据兜底。 */
export function WorkdayModal({ http, open, workdays, onClose, onSaved }: {
  http: PluginPageProps['http']; open: boolean; workdays: Workday[]; onClose: () => void; onSaved: () => void
}) {
  const [date, setDate] = useState<dayjs.Dayjs | null>(null)
  const [kind, setKind] = useState<'REST' | 'WORKDAY'>('REST')
  const [name, setName] = useState('')
  const [busy, setBusy] = useState(false)

  async function add() {
    if (!date) { message.error('请选择日期'); return }
    setBusy(true)
    try {
      await http.post('/api/v1/workdays', { date: date.format('YYYY-MM-DD'), kind, name: name.trim() || null })
      setDate(null)
      setName('')
      onSaved()
    } catch (cause) {
      showError(cause)
    } finally {
      setBusy(false)
    }
  }

  async function remove(row: Workday) {
    try {
      await http.del(`/api/v1/workdays/${row.date}`)
      onSaved()
    } catch (cause) {
      showError(cause)
    }
  }

  return (
    <Modal title="工作日设置" open={open} onCancel={onClose} footer={null} width={620} destroyOnHidden>
      <Typography.Paragraph type="secondary" style={{ fontSize: 12 }}>
        无覆盖的日期按默认规则（周一~周五工作日、周六日休息），并优先采用内置的法定节假日 / 调休数据。
        这里手动登记可覆盖上述判定（平台级，所有项目共用）。
      </Typography.Paragraph>
      <Space wrap size={8} style={{ marginBottom: 12 }}>
        <DatePicker value={date} onChange={setDate} placeholder="日期" style={{ width: 160 }} />
        <Select value={kind} onChange={(value) => setKind(value)} style={{ width: 120 }}
          options={[{ value: 'REST', label: '休息日' }, { value: 'WORKDAY', label: '工作日（补班）' }]} />
        <Input placeholder="名称（如 国庆节 / 调休）" value={name} onChange={(event) => setName(event.target.value)} style={{ width: 220 }} />
        <Button type="primary" icon={<PlusOutlined />} loading={busy} onClick={() => void add()}>保存</Button>
      </Space>
      <Space wrap size={8}>
        {workdays.length === 0 && <Typography.Text type="secondary">暂无覆盖</Typography.Text>}
        {workdays.map((row) => (
          <Tag key={row.date} color={row.kind === 'WORKDAY' ? 'blue' : 'orange'} closable onClose={(event) => { event.preventDefault(); void remove(row) }}>
            {row.date} {row.name ?? (row.kind === 'WORKDAY' ? '补班' : '休息')}
          </Tag>
        ))}
      </Space>
      {holidayOf(dayjs()) !== null && (
        <Typography.Paragraph type="secondary" style={{ fontSize: 12, marginTop: 12 }}>
          提示：内置节假日数据已覆盖近年法定节假日与调休，手动覆盖仅在需要调整时使用。
        </Typography.Paragraph>
      )}
    </Modal>
  )
}

import { useCallback, useEffect, useMemo, useRef, useState } from 'react'
import { Button, InputNumber, Select, Spin, Tooltip, Typography } from 'antd'
import {
  CheckCircleFilled, ClearOutlined, DragOutlined, HighlightOutlined, UndoOutlined,
  ZoomInOutlined, ZoomOutOutlined,
} from '@ant-design/icons'
import NoteMinimap from './NoteMinimap'
import NoteGroupRail from './NoteGroupRail'
import { NoteMarkdown } from './NoteMarkdown'

/**
 * 便签墙式**自由画布**：便签可拖动（移动）与拖右下角（缩放），坐标与大小由父级持久化。
 *
 * <p>交互（个人便签与项目便签墙共用，见 {@link NoteWall}）：</p>
 * <ul>
 *   <li>空白处**右键** → **直接**在落点新建便签；</li>
 *   <li>便签**双击** → 编辑正文；</li>
 *   <li>便签**右键单击** → 按调色板顺序**换到下一个颜色**；</li>
 *   <li>**删除不带确认弹窗**：走**直接删 + 撤销条**（Gmail 式，由父级实现）。为防误操作，
 *       **没有长按删除手势**——左键长按与拖动冲突、右键长按也容易误触；删除的保险由
 *       「可撤销」承担，而不是由「确认框」承担；</li>
 *   <li>**批量模式**下单击即勾选，配合父级的「删除选中 / 清空」。</li>
 * </ul>
 *
 * <p><b>规模化（需求 15）</b>：便签上百张时——① **视口裁剪**只渲染看得到的（外扩一屏），
 * DOM 不随总数线性膨胀；② **缩放**（滚轮 / 按钮，0.25×–2×）缩小时便签只显**色块 + 首行**，
 * 一屏看全局；③ 右下角**小地图**标出便签分布与当前视口，可点击跳转。</p>
 */
export interface CanvasNote {
  id: number
  content: string
  color: string
  creator?: string
  updateTime?: string
  /** 分组标签（H-2）：画布按它分组、可折叠；空/缺省 = 未分组。 */
  tag?: string
  /** 画布坐标与大小（左上角 x/y + 宽高 w/h） */
  x: number
  y: number
  w: number
  h: number
}

/** 一种便签颜色：`token` 落库、`bg` 是画布上的底色。 */
export interface PaletteEntry { token: string; bg: string }

/** 一笔**手绘**：颜色 + 线宽 + 世界坐标点串（矢量，随画布平移；与便签同画布，笔迹在底、便签在上）。 */
export interface Stroke { color: string; width: number; points: number[][] }

/** 画笔可选颜色。 */
const PEN_COLORS = [
  { value: '#1677ff', label: '蓝' }, { value: '#f5222d', label: '红' },
  { value: '#52c41a', label: '绿' }, { value: '#fa8c16', label: '橙' }, { value: '#000000', label: '黑' },
]

/** 内置调色板（未配置 `note.colors` 时用它）。 */
export const DEFAULT_PALETTE: PaletteEntry[] = [
  { token: 'yellow', bg: '#fffbe6' },
  { token: 'green', bg: '#f6ffed' },
  { token: 'blue', bg: '#e6f4ff' },
  { token: 'pink', bg: '#fff0f6' },
  { token: 'purple', bg: '#f9f0ff' },
  { token: 'orange', bg: '#fff7e6' },
  { token: 'cyan', bg: '#e6fffb' },
  { token: 'red', bg: '#fff1f0' },
  { token: 'lime', bg: '#fcffe6' },
  { token: 'gray', bg: '#f5f5f5' },
]

/**
 * 解析基础配置里的调色板（`note.colors` = `token:#hex,token:#hex,…`）。
 * 空值 / 解析不出任何一项时回落 {@link DEFAULT_PALETTE}。
 */
export function parsePalette(raw?: string | null): PaletteEntry[] {
  const parts = (raw ?? '').split(',').map((item) => item.trim()).filter(Boolean)
  const entries: PaletteEntry[] = []
  for (const part of parts) {
    const [token, bg] = part.split(':').map((piece) => piece.trim())
    if (token && bg && /^#[0-9a-fA-F]{3,8}$/.test(bg)) {
      entries.push({ token, bg })
    }
  }
  return entries.length > 0 ? entries : DEFAULT_PALETTE
}

/** 缩放下限：太小的便签点不动也看不清内容。 */
const MIN_W = 120
const MIN_H = 70
/** 「一键整理」用到的等大便签尺寸与间距（像素） */
const TIDY_W = 220
const TIDY_H = 150
const TIDY_GAP = 16
const TIDY_PAD = 16
/** 缩放下限 / 上限与每档步进（0.25×–2×，见需求 15）。 */
const MIN_SCALE = 0.25
const MAX_SCALE = 2
const ZOOM_STEP = 1.2
/** 缩到该值以下时便签**只显色块 + 首行**（细节看不清，画多了纯属浪费渲染）。 */
const SIMPLIFY_SCALE = 0.5
/** 视口裁剪的**外扩比例**：多渲染半屏，滚动时不至于一片空白。 */
const CULL_MARGIN = 0.5
/** 便签数达到该值才显示小地图（少了没必要，也避免挡住空白操作区）。 */
const MINIMAP_MIN_NOTES = 12

interface Props {
  notes: CanvasNote[]
  /** 能否拖动 / 缩放 / 改色 / 删除（个人便签恒为真；项目便签看权限）。 */
  canManage: boolean
  loading?: boolean
  /** 调色板（token → 底色）。 */
  palette: PaletteEntry[]
  /** 批量模式：单击便签是勾选而非拖动。 */
  selectMode?: boolean
  selectedIds?: number[]
  onToggleSelect?: (id: number) => void
  /** 「一键整理」信号：数值变化即把便签摆成整齐网格并回写（0/不变则不触发）。 */
  tidySignal?: number
  /** 手绘层（不传 = 这块画布不支持手绘：不显示画笔工具、不渲染笔迹）。 */
  strokes?: Stroke[]
  /** 手绘层变化（画完一笔 / 擦掉一笔 / 撤销）：父级持久化整层。 */
  onStrokes?: (strokes: Stroke[]) => void
  /** 一次拖动 / 缩放结束：父级把新坐标与大小持久化。 */
  onBox: (id: number, box: { x: number; y: number; w: number; h: number }) => void
  /** 双击便签 → 编辑。 */
  onEdit: (note: CanvasNote) => void
  /** 便签**右键单击** → 按调色板顺序换到下一个颜色（父级知道调色板，所以由它算）。 */
  onCycleColor: (note: CanvasNote) => void
  /** 画布空白处**右键直接**在落点新建便签（不再弹中间菜单）。 */
  onCanvasCreate?: (point: { x: number; y: number }) => void
  /**
   * 检索命中的便签 id：非空时**未命中的便签淡化**（不删除、不隐藏），保留空间上下文，
   * 一眼看出「命中的在哪」（需求 15 的「找得到」）。
   */
  matchIds?: number[] | null
  /** 分组栏（H-2）：显示左侧按标签聚合的分组栏（每组可折叠）。 */
  groupBar?: boolean
  /** 已折叠的分组标签（空串 = 未分组）：这些分组的便签在画布上**隐藏**。 */
  collapsedTags?: string[]
  onToggleTag?: (tag: string) => void
  onExpandAllTags?: () => void
  onCollapseAllTags?: () => void
}

/** 一次拖动 / 缩放的会话：模式 + 目标便签 + 起手鼠标位置 + 起手框 + 当前框（松手时持久化）。 */
interface DragSession {
  mode: 'move' | 'resize'
  id: number
  startX: number
  startY: number
  box: { x: number; y: number; w: number; h: number }
  next: { x: number; y: number; w: number; h: number }
}

export default function NoteCanvas({
  notes, canManage, loading = false, palette, selectMode = false, selectedIds = [],
  onToggleSelect, tidySignal = 0, strokes, onStrokes, onBox, onEdit, onCycleColor, onCanvasCreate,
  matchIds = null, groupBar = false, collapsedTags = [], onToggleTag, onExpandAllTags, onCollapseAllTags,
}: Props) {
  const canvasRef = useRef<HTMLDivElement>(null)
  /** 视图平移量（**屏幕像素**）：世界层 `left=-offset`；无边画布靠它漫游——便签坐标是世界坐标（可正可负） */
  const [offset, setOffset] = useState({ x: 0, y: 0 })
  /** 视图缩放（0.25×–2×）：世界层整体 `scale`。屏幕点 s 与世界点 w 的关系：`s = scale·w − offset` */
  const [scale, setScale] = useState(1)
  /** 画布可视尺寸（视口裁剪与小地图都要用；用 ResizeObserver 跟着走） */
  const [size, setSize] = useState({ w: 0, h: 0 })
  /** 手绘工具：选择（拖动/平移）/ 画笔 / 橡皮（点笔迹删掉它）。只有给了 onStrokes 才用得上。 */
  const [tool, setTool] = useState<'pan' | 'pen' | 'eraser'>('pan')
  const [penColor, setPenColor] = useState('#1677ff')
  const [penWidth, setPenWidth] = useState(3)
  /** 正在画的那一笔（跟随鼠标预览，松手才落库） */
  const [draft, setDraft] = useState<Stroke | null>(null)
  /** 拖拽中的本地位移（不必等接口回来就跟着鼠标走）。props.notes 变化时重新同步。 */
  const [live, setLive] = useState<CanvasNote[]>(notes)
  const [activeId, setActiveId] = useState<number | null>(null)
  const dragRef = useRef<DragSession | null>(null)
  /** 右键这一下是否已处理（防 onContextMenu 与 onMouseUp 双触发换色）。 */
  const rightHandledRef = useRef(false)

  useEffect(() => setLive(notes), [notes])

  /** 已折叠的分组标签集合（H-2）：这些组的便签在画布上隐藏。 */
  const collapsedSet = useMemo(() => new Set(collapsedTags), [collapsedTags])
  /** 参与渲染的便签 = 全部 − 已折叠分组 */
  const shown = useMemo(
    () => (collapsedSet.size === 0 ? live : live.filter((note) => !collapsedSet.has(note.tag ?? ''))),
    [live, collapsedSet])

  // 画布尺寸：视口裁剪与小地图都依赖它（容器随窗口 / 全屏变化，用 ResizeObserver 跟）
  useEffect(() => {
    const element = canvasRef.current
    if (!element) {
      return
    }
    const sync = () => setSize({ w: element.clientWidth, h: element.clientHeight })
    sync()
    const observer = new ResizeObserver(sync)
    observer.observe(element)
    return () => observer.disconnect()
  }, [])

  // 滚轮缩放：以**光标为锚点**（光标下的世界点不动）。要 preventDefault 阻止页面滚动，
  // 故用原生监听（React 的 onWheel 在部分浏览器被当被动监听，阻止不了默认行为）。
  useEffect(() => {
    const element = canvasRef.current
    if (!element) {
      return
    }
    const onWheel = (event: WheelEvent) => {
      event.preventDefault()
      const rect = element.getBoundingClientRect()
      const sx = event.clientX - rect.left
      const sy = event.clientY - rect.top
      setScale((prev) => {
        const next = Math.min(MAX_SCALE, Math.max(MIN_SCALE, prev * (event.deltaY < 0 ? ZOOM_STEP : 1 / ZOOM_STEP)))
        if (next === prev) {
          return prev
        }
        // 让 (sx,sy) 处的世界点在新缩放下仍落在同一屏幕位置
        setOffset((off) => ({
          x: next * ((sx + off.x) / prev) - sx,
          y: next * ((sy + off.y) / prev) - sy,
        }))
        return next
      })
    }
    element.addEventListener('wheel', onWheel, { passive: false })
    return () => element.removeEventListener('wheel', onWheel)
  }, [])

  const bgOf = useCallback((token: string) => (
    palette.find((entry) => entry.token === token)?.bg ?? palette[0]?.bg ?? '#fffbe6'
  ), [palette])

  /** 当前可见的**世界矩形**（视口），缩放/平移都在这个世界坐标系里表达 */
  const viewport = useMemo(() => ({
    x: offset.x / scale, y: offset.y / scale, w: size.w / scale, h: size.h / scale,
  }), [offset, scale, size])

  /** 检索命中集合（null = 不检索，不淡化任何便签） */
  const matchSet = useMemo(() => (matchIds ? new Set(matchIds) : null), [matchIds])

  /**
   * 视口裁剪：只渲染与「视口外扩半屏」相交的便签——**上百张时 DOM 不随总数线性膨胀**。
   * 尚未量到尺寸（首帧 / 容器高度暂为 0）时先全渲染，免得整块空白。
   */
  const visibleNotes = useMemo(() => {
    if (size.w === 0 || size.h === 0) {
      return shown
    }
    const marginX = viewport.w * CULL_MARGIN
    const marginY = viewport.h * CULL_MARGIN
    const left = viewport.x - marginX
    const top = viewport.y - marginY
    const right = viewport.x + viewport.w + marginX
    const bottom = viewport.y + viewport.h + marginY
    return shown.filter((note) => note.x < right && note.x + note.w > left
      && note.y < bottom && note.y + note.h > top)
  }, [shown, viewport, size.w])

  /** 缩得够小时便签只显色块 + 首行（细节看不清，画了也是浪费） */
  const simplified = scale < SIMPLIFY_SCALE

  /**
   * 「一键整理」：把便签按**当前所在位置**（上→下、左→右）摆成等大网格，并逐个回写坐标与大小。
   * 网格从世界原点起铺，整理后视图**回到原点**（不然便签可能在屏幕外）。
   */
  useEffect(() => {
    if (!tidySignal || !canManage) {
      return
    }
    const width = canvasRef.current?.clientWidth ?? 900
    const cols = Math.max(1, Math.floor((width - TIDY_PAD * 2 + TIDY_GAP) / (TIDY_W + TIDY_GAP)))
    const ordered = [...notes].sort((a, b) => (a.y - b.y) || (a.x - b.x))
    const boxes = ordered.map((note, index) => ({
      id: note.id,
      x: TIDY_PAD + (index % cols) * (TIDY_W + TIDY_GAP),
      y: TIDY_PAD + Math.floor(index / cols) * (TIDY_H + TIDY_GAP),
      w: TIDY_W,
      h: TIDY_H,
    }))
    // 先本地摆好（父级不会因回写而重取列表），再逐个持久化
    setLive((prev) => prev.map((note) => {
      const box = boxes.find((item) => item.id === note.id)
      return box ? { ...note, x: box.x, y: box.y, w: box.w, h: box.h } : note
    }))
    setOffset({ x: 0, y: 0 })
    setScale(1)
    boxes.forEach((box) => onBox(box.id, { x: box.x, y: box.y, w: box.w, h: box.h }))
    // 只在信号变化时跑一次（用当次渲染的最新 notes / onBox）
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [tidySignal])

  /** 世界坐标：视口内点 → 画布坐标（`w = (屏幕点 + offset) / scale`，见组件顶部的关系式） */
  function toWorld(event: { clientX: number; clientY: number }): number[] {
    const rect = canvasRef.current?.getBoundingClientRect()
    if (!rect) {
      return [0, 0]
    }
    return [(event.clientX - rect.left + offset.x) / scale, (event.clientY - rect.top + offset.y) / scale]
  }

  /** 按钮缩放：以**视口中心**为锚点（滚轮缩放则以光标为锚点，见上面的 wheel 监听）。 */
  function zoomBy(factor: number) {
    setScale((prev) => {
      const next = Math.min(MAX_SCALE, Math.max(MIN_SCALE, prev * factor))
      if (next === prev) {
        return prev
      }
      const cx = size.w / 2
      const cy = size.h / 2
      setOffset((off) => ({ x: next * ((cx + off.x) / prev) - cx, y: next * ((cy + off.y) / prev) - cy }))
      return next
    })
  }

  /** 空白处左键：画笔 → 起一笔；橡皮 → 点掉笔迹；否则 → 平移画布。右键留给「在此新建」。 */
  function onBackgroundMouseDown(event: React.MouseEvent) {
    if (event.button !== 0 || selectMode) {
      return
    }
    if (onStrokes && canManage && tool === 'pen') {
      startStroke(event)
      return
    }
    if (onStrokes && canManage && tool === 'eraser') {
      eraseAt(event)
      return
    }
    const start = { x: event.clientX, y: event.clientY, ox: offset.x, oy: offset.y }
    const onMove = (moveEvent: MouseEvent) => setOffset({
      x: start.ox - (moveEvent.clientX - start.x),
      y: start.oy - (moveEvent.clientY - start.y),
    })
    const onUp = () => {
      window.removeEventListener('mousemove', onMove)
      window.removeEventListener('mouseup', onUp)
    }
    window.addEventListener('mousemove', onMove)
    window.addEventListener('mouseup', onUp)
    event.preventDefault()
  }

  /** 起一笔：跟随鼠标收集世界坐标点，松手落库。 */
  function startStroke(event: React.MouseEvent) {
    const points: number[][] = [toWorld(event)]
    setDraft({ color: penColor, width: penWidth, points: [...points] })
    const onMove = (moveEvent: MouseEvent) => {
      points.push(toWorld(moveEvent))
      setDraft({ color: penColor, width: penWidth, points: [...points] })
    }
    const onUp = () => {
      window.removeEventListener('mousemove', onMove)
      window.removeEventListener('mouseup', onUp)
      setDraft(null)
      if (points.length > 1) {
        onStrokes?.([...(strokes ?? []), { color: penColor, width: penWidth, points }])
      }
    }
    window.addEventListener('mousemove', onMove)
    window.addEventListener('mouseup', onUp)
    event.preventDefault()
  }

  /** 橡皮：点到哪一笔（离落点足够近）就删掉那一笔。 */
  function eraseAt(event: React.MouseEvent) {
    if (!strokes) {
      return
    }
    const [px, py] = toWorld(event)
    const near = (stroke: Stroke) => stroke.points.some(
      ([x, y]) => Math.hypot(x - px, y - py) <= Math.max(10, stroke.width + 6))
    const kept = strokes.filter((stroke) => !near(stroke))
    if (kept.length !== strokes.length) {
      onStrokes?.(kept)
    }
  }

  useEffect(() => {
    if (activeId === null) {
      return
    }
    const onMove = (event: MouseEvent) => {
      const drag = dragRef.current
      if (!drag) {
        return
      }
      const dx = event.clientX - drag.startX
      const dy = event.clientY - drag.startY
      // 移动只改 x/y（**无边画布：坐标可正可负**，不夹到 0）；缩放只改 w/h（缩放到下限为止）
      drag.next = drag.mode === 'move'
        ? { x: drag.box.x + dx, y: drag.box.y + dy, w: drag.box.w, h: drag.box.h }
        : { x: drag.box.x, y: drag.box.y, w: Math.max(MIN_W, drag.box.w + dx), h: Math.max(MIN_H, drag.box.h + dy) }
      setLive((prev) => prev.map((note) => (note.id === drag.id ? { ...note, ...drag.next } : note)))
    }
    const onUp = () => {
      const drag = dragRef.current
      dragRef.current = null
      setActiveId(null)
      // 没真动过（只是点了一下 / 右键）就不必回写
      if (drag && (drag.next.x !== drag.box.x || drag.next.y !== drag.box.y
        || drag.next.w !== drag.box.w || drag.next.h !== drag.box.h)) {
        onBox(drag.id, drag.next)
      }
    }
    window.addEventListener('mousemove', onMove)
    window.addEventListener('mouseup', onUp)
    return () => {
      window.removeEventListener('mousemove', onMove)
      window.removeEventListener('mouseup', onUp)
    }
  }, [activeId, onBox])

  const begin = useCallback((mode: 'move' | 'resize', note: CanvasNote, event: React.MouseEvent) => {
    // 只认左键：右键要留给「换色」手势，别顺手拖走
    if (!canManage || event.button !== 0) {
      return
    }
    const box = { x: note.x, y: note.y, w: note.w, h: note.h }
    dragRef.current = { mode: mode === 'resize' ? 'resize' : 'move', id: note.id, startX: event.clientX, startY: event.clientY, box, next: box }
    setActiveId(note.id)
    event.preventDefault()
    event.stopPropagation()
    // 长按删除手势已移除：左键按住 = 拖动（两者冲突，见类注释）；删除的保险由「撤销条」承担
  }, [canManage])

  /**
   * 便签按下：
   * **左键** → 批量模式勾选，否则开始拖动 / 缩放（**没有长按删除**——它与拖动冲突）；
   * **右键** → 一按一放换下一个颜色（**没有右键长按删除**——易误触；删除走撤销条）。
   */
  function onNoteMouseDown(note: CanvasNote, event: React.MouseEvent) {
    if (!canManage) {
      return
    }
    if (event.button === 2 && !selectMode) {
      rightHandledRef.current = false
      return
    }
    if (event.button !== 0) {
      return
    }
    if (selectMode) {
      onToggleSelect?.(note.id)
      event.preventDefault()
      event.stopPropagation()
      return
    }
    begin('move', note, event)
  }

  /** 便签**右键松开**：换下一个颜色（右键长按删除已移除，见类注释）。 */
  function onNoteMouseUp(note: CanvasNote, event: React.MouseEvent) {
    if (event.button !== 2 || !canManage) {
      return
    }
    if (!rightHandledRef.current && !selectMode) {
      onCycleColor(note)
    }
    rightHandledRef.current = false
  }

  /** 空白处**右键**：直接在落点新建便签（落点取世界坐标——滚到哪儿就建在哪儿）。 */
  function onCanvasContextMenu(event: React.MouseEvent) {
    if (!canManage || !onCanvasCreate) {
      return
    }
    event.preventDefault()
    const [x, y] = toWorld(event)
    onCanvasCreate({ x, y })
  }

  return (
    <div style={{ display: 'flex', flexDirection: 'column', flex: 1, minHeight: 0, gap: 8 }}>
      {/* 手绘工具条：放在画布**上方**的独立一行——不再浮在画布上，任何位置的便签都不会被它遮挡 */}
      {onStrokes && canManage && (
        <div style={{
          display: 'flex', gap: 6, alignItems: 'center', alignSelf: 'flex-start',
          background: '#fff', border: '1px solid #f0f0f0', borderRadius: 8, padding: '4px 8px',
          boxShadow: '0 1px 4px rgba(0,0,0,0.08)',
        }}>
          <Tooltip title="选择 / 拖动画布">
            <Button size="small" type={tool === 'pan' ? 'primary' : 'text'} icon={<DragOutlined />}
              onClick={() => setTool('pan')} />
          </Tooltip>
          <Tooltip title="画笔">
            <Button size="small" type={tool === 'pen' ? 'primary' : 'text'} icon={<HighlightOutlined />}
              onClick={() => setTool('pen')} />
          </Tooltip>
          <Tooltip title="橡皮（点一下笔迹就删掉它）">
            <Button size="small" type={tool === 'eraser' ? 'primary' : 'text'} icon={<ClearOutlined />}
              onClick={() => setTool('eraser')} />
          </Tooltip>
          <Select size="small" style={{ width: 74 }} value={penColor} onChange={setPenColor} options={PEN_COLORS} />
          <InputNumber size="small" min={1} max={24} style={{ width: 62 }} value={penWidth}
            onChange={(value) => setPenWidth((value as number) ?? 3)} />
          <Tooltip title="撤销上一笔">
            <Button size="small" type="text" icon={<UndoOutlined />} disabled={!strokes || strokes.length === 0}
              onClick={() => onStrokes((strokes ?? []).slice(0, -1))} />
          </Tooltip>
        </div>
      )}
      {/* 画布区：分组栏（可选）在左，画布占其余——一个 flex 行 */}
      <div style={{ display: 'flex', flex: 1, minHeight: 0, gap: 8 }}>
        {groupBar && (
          <NoteGroupRail
            notes={live}
            collapsed={collapsedTags}
            onToggle={(tag) => onToggleTag?.(tag)}
            onExpandAll={() => onExpandAllTags?.()}
            onCollapseAll={() => onCollapseAllTags?.()}
          />
        )}
      <div
        ref={canvasRef}
        style={{
          position: 'relative', flex: 1, minWidth: 0, minHeight: 0, overflow: 'hidden', border: '1px solid #f0f0f0',
          borderRadius: 8, background: '#fafafa',
          backgroundImage: 'radial-gradient(#e6e6e6 1px, transparent 1px)', backgroundSize: '20px 20px',
          // 网格随画布一起平移，才有「无边画布」的手感
          backgroundPosition: `${-offset.x}px ${-offset.y}px`,
        }}
      >
      {/* 背景层：空白处左键 = 画笔 / 橡皮 / **平移画布**（看当前工具），右键 = **直接新建便签** */}
      <div
        style={{
          position: 'absolute', inset: 0,
          cursor: onStrokes && canManage && tool === 'pen' ? 'crosshair'
            : onStrokes && canManage && tool === 'eraser' ? 'cell' : 'grab',
        }}
        onContextMenu={onCanvasContextMenu}
        onMouseDown={onBackgroundMouseDown}
      />
      {/* 世界层：按 -offset 平移、按 scale 缩放（transform-origin 0 0）；便签与笔迹都按世界坐标绝对定位 */}
      <div className="hermitix-orbit-note-world" style={{
        position: 'absolute', left: -offset.x, top: -offset.y,
        transform: `scale(${scale})`, transformOrigin: '0 0',
      }}>
        {/* 手绘层：矢量笔迹（随画布平移），在便签**下面**；只读视图也要画出来 */}
        {strokes !== undefined && (
          <svg style={{
            position: 'absolute', left: 0, top: 0, width: 1, height: 1, overflow: 'visible', pointerEvents: 'none',
          }}>
            {(strokes ?? []).map((stroke, index) => (
              <polyline key={index} points={stroke.points.map((point) => `${point[0]},${point[1]}`).join(' ')}
                fill="none" stroke={stroke.color} strokeWidth={stroke.width}
                strokeLinecap="round" strokeLinejoin="round" />
            ))}
            {draft && (
              <polyline points={draft.points.map((point) => `${point[0]},${point[1]}`).join(' ')}
                fill="none" stroke={draft.color} strokeWidth={draft.width}
                strokeLinecap="round" strokeLinejoin="round" />
            )}
          </svg>
        )}
      {visibleNotes.map((note) => {
        const selected = selectedIds.includes(note.id)
        // 检索未命中 → 淡化（保留空间上下文，不隐藏）
        const dimmed = matchSet !== null && !matchSet.has(note.id)
        return (
            <div
              key={note.id}
              className="hermitix-orbit-note"
              onMouseDown={(event) => onNoteMouseDown(note, event)}
              onMouseUp={(event) => onNoteMouseUp(note, event)}
              // 便签上不要浏览器的右键菜单：右键是「换色」手势（删除走父级的撤销条）
              onContextMenu={(event) => { event.preventDefault(); event.stopPropagation() }}
              onDoubleClick={() => { if (!selectMode && canManage) { onEdit(note) } }}
              style={{
                position: 'absolute', left: note.x, top: note.y, width: note.w, height: note.h,
                padding: 10, borderRadius: 6, overflow: 'hidden',
                cursor: selectMode ? 'pointer' : canManage ? 'move' : 'default',
                background: bgOf(note.color),
                boxShadow: activeId === note.id ? '0 6px 16px rgba(0,0,0,0.2)' : '0 1px 4px rgba(0,0,0,0.12)',
                outline: selectMode && selected ? '2px solid #1677ff' : undefined,
                opacity: dimmed ? 0.18 : 1,
                userSelect: 'none',
              }}
            >
              {simplified ? (
                // 缩得很小时只显色块 + 首行（见 SIMPLIFY_SCALE）
                <div style={{ fontSize: 12, whiteSpace: 'nowrap', overflow: 'hidden', textOverflow: 'ellipsis' }}>
                  {note.content.split('\n')[0] || '（空）'}
                </div>
              ) : (
                <>
                  <div style={{ marginBottom: 6 }}>
                    <NoteMarkdown content={note.content} />
                  </div>
                  <Typography.Text type="secondary" style={{ fontSize: 12 }}>
                    {note.creator ? `${note.creator} · ` : ''}{note.updateTime ?? ''}
                  </Typography.Text>
                </>
              )}
              {/* 批量模式：勾选标记 */}
              {selectMode && (
                <CheckCircleFilled
                  style={{ position: 'absolute', right: 6, top: 6, fontSize: 18, color: selected ? '#1677ff' : '#d9d9d9' }}
                />
              )}
              {/* 右下角缩放把手（拖它只改大小；批量模式下不显示） */}
              {canManage && !selectMode && (
                <div
                  onMouseDown={(event) => begin('resize', note, event)}
                  style={{
                    position: 'absolute', right: 0, bottom: 0, width: 14, height: 14,
                    cursor: 'nwse-resize',
                    background: 'linear-gradient(135deg, transparent 50%, rgba(0,0,0,0.18) 50%)',
                    borderBottomRightRadius: 6,
                  }}
                />
              )}
            </div>
        )
        })}
      </div>
      {/* 缩放控件（0.25×–2×）：小而常驻；点击以视口中心为锚点缩放 */}
      <div
        style={{
          position: 'absolute', left: 12, bottom: 12, zIndex: 5, display: 'flex', alignItems: 'center', gap: 2,
          background: 'rgba(255,255,255,0.92)', border: '1px solid #e0e0e0', borderRadius: 6, padding: '2px 6px',
          boxShadow: '0 1px 6px rgba(0,0,0,0.12)',
        }}
        onMouseDown={(event) => event.stopPropagation()}
        onContextMenu={(event) => event.stopPropagation()}
      >
        <Tooltip title="缩小">
          <Button size="small" type="text" icon={<ZoomOutOutlined />}
            onClick={() => zoomBy(1 / ZOOM_STEP)} disabled={scale <= MIN_SCALE} />
        </Tooltip>
        <Button size="small" type="text" style={{ minWidth: 52, fontSize: 12 }}
          onClick={() => setScale(1)} title="回到 100%">
          {Math.round(scale * 100)}%
        </Button>
        <Tooltip title="放大">
          <Button size="small" type="text" icon={<ZoomInOutlined />}
            onClick={() => zoomBy(ZOOM_STEP)} disabled={scale >= MAX_SCALE} />
        </Tooltip>
      </div>
      {/* 小地图：便签够多才出现（少了没必要，也免得挡住右下角的空白操作区） */}
      {shown.length >= MINIMAP_MIN_NOTES && (
        <NoteMinimap
          notes={shown}
          viewport={viewport}
          colorOf={(note) => bgOf(note.color)}
          onJump={(point) => setOffset({ x: scale * point.x - size.w / 2, y: scale * point.y - size.h / 2 })}
        />
      )}
      {/* 载入指示：不拦截鼠标（否则挡住画布右键新建） */}
      <Spin spinning={loading} style={{ position: 'absolute', inset: 0, pointerEvents: 'none' }}>
        <div style={{ position: 'absolute', inset: 0 }} />
      </Spin>
      </div>
      </div>
    </div>
  )
}

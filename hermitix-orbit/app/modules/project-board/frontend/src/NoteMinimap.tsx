import type { CanvasNote } from './NoteCanvas'

/**
 * 便签墙**小地图**（需求 15）：右下角一张缩略图，一眼看清**便签分布**与**当前视口**在哪，
 * 点任意位置即把视图跳到那里。上百张便签时，靠拖动找位置不现实，小地图是「找得到」的第一件工具。
 *
 * <p>纯展示 + 一次点击：不做拖拽手柄，避免与画布自身的拖动抢事件。便签用**底色块**画（不画文字），
 * 视口用蓝框标出。</p>
 */
interface MinimapProps {
  notes: CanvasNote[]
  /** 当前可见的**世界矩形**（左上角 + 宽高），由画布按平移/缩放算好传入 */
  viewport: { x: number; y: number; w: number; h: number }
  /** 便签底色（token → 颜色由画布给，这里不重复调色板逻辑） */
  colorOf: (note: CanvasNote) => string
  /** 点击缩略图：把视图中心跳到这个**世界坐标**点 */
  onJump: (point: { x: number; y: number }) => void
  width?: number
  height?: number
}

/** 世界坐标 → 缩略图的映射参数（一次性算好，画便签与视口都用它）。 */
interface Fit { k: number; minX: number; minY: number; pad: number }

function fitOf(bounds: { minX: number; minY: number; maxX: number; maxY: number }, width: number, height: number): Fit {
  const pad = 8
  const worldW = Math.max(1, bounds.maxX - bounds.minX)
  const worldH = Math.max(1, bounds.maxY - bounds.minY)
  // 留 8px 边距；等比缩放取较小者，保证整片内容都装得下
  const k = Math.min((width - pad * 2) / worldW, (height - pad * 2) / worldH)
  return { k, minX: bounds.minX, minY: bounds.minY, pad }
}

export default function NoteMinimap({ notes, viewport, colorOf, onJump, width = 180, height = 130 }: MinimapProps) {
  if (notes.length === 0) {
    return null
  }
  // 内容边界 = 全部便签 ∪ 当前视口：只框便签会让视口框跑出图外，带上视口才始终画得下
  const boxes = notes.map((note) => ({ x: note.x, y: note.y, w: note.w, h: note.h }))
  boxes.push({ x: viewport.x, y: viewport.y, w: viewport.w, h: viewport.h })
  const bounds = {
    minX: Math.min(...boxes.map((box) => box.x)),
    minY: Math.min(...boxes.map((box) => box.y)),
    maxX: Math.max(...boxes.map((box) => box.x + box.w)),
    maxY: Math.max(...boxes.map((box) => box.y + box.h)),
  }
  const fit = fitOf(bounds, width, height)
  const px = (x: number) => fit.pad + (x - fit.minX) * fit.k
  const py = (y: number) => fit.pad + (y - fit.minY) * fit.k

  return (
    <div
      className="hermitix-orbit-minimap"
      title="小地图：点一下跳到该位置"
      style={{
        position: 'absolute', right: 12, bottom: 12, width, height, zIndex: 5,
        background: 'rgba(255,255,255,0.92)', border: '1px solid #e0e0e0', borderRadius: 6,
        boxShadow: '0 1px 6px rgba(0,0,0,0.12)', overflow: 'hidden',
      }}
      onMouseDown={(event) => event.stopPropagation()}
      onClick={(event) => {
        const rect = event.currentTarget.getBoundingClientRect()
        onJump({
          x: fit.minX + (event.clientX - rect.left - fit.pad) / fit.k,
          y: fit.minY + (event.clientY - rect.top - fit.pad) / fit.k,
        })
      }}
    >
      <svg width={width} height={height} style={{ display: 'block' }}>
        {notes.map((note) => (
          <rect key={note.id} x={px(note.x)} y={py(note.y)}
            width={Math.max(2, note.w * fit.k)} height={Math.max(2, note.h * fit.k)}
            fill={colorOf(note)} stroke="#d0d0d0" strokeWidth={0.5} rx={1} />
        ))}
        {/* 当前视口框：拖动 / 缩放画布时它跟着动，是「我在这」的唯一提示 */}
        <rect x={px(viewport.x)} y={py(viewport.y)}
          width={Math.max(3, viewport.w * fit.k)} height={Math.max(3, viewport.h * fit.k)}
          fill="rgba(22,119,255,0.08)" stroke="#1677ff" strokeWidth={1.5} />
      </svg>
    </div>
  )
}

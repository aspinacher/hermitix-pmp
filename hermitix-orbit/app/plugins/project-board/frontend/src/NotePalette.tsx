import { useState } from 'react'
import { Button, ColorPicker, Popconfirm, Popover, Space, Tooltip, Typography } from 'antd'
import { BgColorsOutlined, DeleteOutlined, DownOutlined, PlusOutlined, ReloadOutlined, UpOutlined } from '@ant-design/icons'
import type { PaletteEntry } from './NoteCanvas'

/**
 * 便签**调色板**：在系统默认（基础配置 `note.colors`，或内置 `DEFAULT_PALETTE`）之上，
 * 允许用户在便签墙工具栏里**自定义自己的颜色列表**。
 *
 * <ul>
 *   <li>**顺序 = 右键换色的循环顺序**：便签上右键单击 → 换到列表里的下一个颜色；</li>
 *   <li>存在**本机**（localStorage）：这是个人的看图/记录习惯，不该改系统配置、也不该影响别人；
 *       工具栏里有「恢复默认」一键回到系统那一套；</li>
 *   <li>**token 要稳**：后端只做字符白名单（`[A-Za-z0-9_-]{1,24}`），便签存的是 token。
 *       所以改已有颜色时**保持 token 不变**（只改底色），新加的颜色取色值十六进制去掉 `#` 当 token——
 *       否则老便签的 color 会对不上，渲染时回落到第一个颜色。</li>
 * </ul>
 */
const STORAGE_KEY = 'hermitix-orbit.wall.palette'

/** 色值白名单（与 NoteCanvas.parsePalette 同一口径）。 */
const HEX = /^#[0-9a-fA-F]{3,8}$/

/** 读本机自定义调色板；没存过或存坏了 → 用系统默认。 */
export function loadPalette(systemPalette: PaletteEntry[]): PaletteEntry[] {
  try {
    const raw = localStorage.getItem(STORAGE_KEY)
    if (!raw) {
      return systemPalette
    }
    const parsed = JSON.parse(raw) as PaletteEntry[]
    const entries = (Array.isArray(parsed) ? parsed : [])
      .filter((entry) => entry && typeof entry.token === 'string' && entry.token && HEX.test(String(entry.bg)))
      .map((entry) => ({ token: entry.token, bg: entry.bg }))
    return entries.length > 0 ? entries : systemPalette
  } catch {
    return systemPalette
  }
}

/** 本机是否自定义过调色板（拉了系统配置后据此决定要不要覆盖当前列表）。 */
export function hasCustomPalette(): boolean {
  try {
    return localStorage.getItem(STORAGE_KEY) !== null
  } catch {
    return false
  }
}

/** 存本机自定义调色板；`null` = 清掉自定义、回到系统默认。 */
export function savePalette(list: PaletteEntry[] | null): void {
  if (list === null) {
    localStorage.removeItem(STORAGE_KEY)
    return
  }
  localStorage.setItem(STORAGE_KEY, JSON.stringify(list))
}

/**
 * 下一个颜色（右键单击换色用）：按调色板**顺序**循环；当前颜色不在列表里（系统改过 / 老数据）
 * 就回到第一个。
 */
export function nextColor(palette: PaletteEntry[], current?: string): PaletteEntry | undefined {
  if (palette.length === 0) {
    return undefined
  }
  const index = palette.findIndex((entry) => entry.token === current)
  return palette[index < 0 ? 0 : (index + 1) % palette.length]
}

/** 由色值生成新颜色的 token：十六进制去掉 `#`（落在后端白名单里，且与已有 token 不冲突时的常见情形）。 */
function tokenOf(hex: string, existing: PaletteEntry[]): string {
  const base = hex.replace('#', '').toLowerCase().slice(0, 24) || 'color'
  let token = base
  let suffix = 2
  while (existing.some((entry) => entry.token === token)) {
    token = `${base.slice(0, 20)}_${suffix++}`
  }
  return token
}

/** 工具栏上的「颜色」按钮：弹出调色板编辑器（改色 / 排序 / 增删 / 恢复默认）。 */
export default function NotePaletteEditor({ palette, systemPalette, onChange }: {
  palette: PaletteEntry[]
  /** 系统默认那一套（「恢复默认」用） */
  systemPalette: PaletteEntry[]
  onChange: (list: PaletteEntry[]) => void
}) {
  const [open, setOpen] = useState(false)
  const update = (list: PaletteEntry[]) => onChange(list)
  const move = (index: number, delta: number) => {
    const next = [...palette]
    const target = index + delta
    if (target < 0 || target >= next.length) {
      return
    }
    ;[next[index], next[target]] = [next[target], next[index]]
    update(next)
  }
  return (
    <Popover
      open={open}
      onOpenChange={setOpen}
      trigger="click"
      placement="bottomRight"
      title="便签颜色（右键便签按此顺序换色）"
      content={(
        <Space orientation="vertical" size={8} style={{ width: 300 }}>
          {palette.map((entry, index) => (
            <Space key={entry.token} size={6} style={{ display: 'flex' }}>
              <ColorPicker
                size="small"
                value={entry.bg}
                onChange={(_, hex) => update(palette.map((item, i) => (
                  i === index ? { token: item.token, bg: typeof hex === 'string' ? hex : item.bg } : item)))}
              />
              <Typography.Text style={{ flex: 1, fontFamily: 'monospace', fontSize: 12 }}>
                {entry.token}
              </Typography.Text>
              <Tooltip title="上移">
                <Button size="small" type="text" icon={<UpOutlined />} disabled={index === 0}
                  onClick={() => move(index, -1)} />
              </Tooltip>
              <Tooltip title="下移">
                <Button size="small" type="text" icon={<DownOutlined />} disabled={index === palette.length - 1}
                  onClick={() => move(index, 1)} />
              </Tooltip>
              <Popconfirm title="删掉这个颜色？" onConfirm={() => update(palette.filter((_, i) => i !== index))}>
                <Button size="small" type="text" danger icon={<DeleteOutlined />} />
              </Popconfirm>
            </Space>
          ))}
          <Space size={6}>
            <ColorPicker
              size="small"
              value="#ffffff"
              onChange={(_, hex) => {
                const value = typeof hex === 'string' && HEX.test(hex) ? hex : '#ffffff'
                update([...palette, { token: tokenOf(value, palette), bg: value }])
              }}
            >
              <Button size="small" icon={<PlusOutlined />}>加一个颜色</Button>
            </ColorPicker>
            <Tooltip title="回到系统配置（基础配置 note.colors）的那一套">
              <Button size="small" icon={<ReloadOutlined />}
                onClick={() => update(systemPalette)}>恢复默认</Button>
            </Tooltip>
          </Space>
          <Typography.Text type="secondary" style={{ fontSize: 12 }}>
            只存在本机；便签上右键单击按此顺序换色，右键按住 0.6 秒是删除。
          </Typography.Text>
        </Space>
      )}
    >
      <Tooltip title="便签颜色列表">
        <Button icon={<BgColorsOutlined />}>颜色</Button>
      </Tooltip>
    </Popover>
  )
}

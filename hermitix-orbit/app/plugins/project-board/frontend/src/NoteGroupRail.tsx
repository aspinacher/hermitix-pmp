import { useMemo } from 'react'
import { Button, Tooltip, Typography } from 'antd'
import { EyeInvisibleOutlined, EyeOutlined } from '@ant-design/icons'
import type { CanvasNote } from './NoteCanvas'

/**
 * 便签墙的**分组栏**（H-2）：把画布上的便签按**标签**聚合，逐组显示「数量 + 折叠开关」。
 *
 * <p>点某一组的眼睛 → 该组**折叠**（其便签从画布上隐藏，展开即恢复）；顶部另有「全部展开 / 全部折叠」。
 * 未打标签的便签归入「未分组」，排在最后。折叠只是**视图**状态（不删数据），由父级按画布持久化。</p>
 */
interface Props {
  notes: CanvasNote[]
  /** 已折叠的分组标签（未分组的哨兵是空串 ''）。 */
  collapsed: string[]
  onToggle: (tag: string) => void
  onExpandAll: () => void
  onCollapseAll: () => void
}

/** 未分组便签的分组键（空标签）。 */
export const UNGROUPED = ''

export default function NoteGroupRail({ notes, collapsed, onToggle, onExpandAll, onCollapseAll }: Props) {
  /** 分组聚合：标签 → 便签数；未分组（空标签）排最后 */
  const groups = useMemo(() => {
    const counts = new Map<string, number>()
    for (const note of notes) {
      const tag = note.tag ?? UNGROUPED
      counts.set(tag, (counts.get(tag) ?? 0) + 1)
    }
    return [...counts.entries()]
      .sort((a, b) => (a[0] === UNGROUPED ? 1 : b[0] === UNGROUPED ? -1 : a[0].localeCompare(b[0], 'zh')))
      .map(([tag, count]) => ({ tag, count }))
  }, [notes])

  const collapsedSet = useMemo(() => new Set(collapsed), [collapsed])

  return (
    <div
      className="hermitix-orbit-note-groups"
      style={{
        width: 172, flex: '0 0 172px', display: 'flex', flexDirection: 'column', gap: 6,
        border: '1px solid #f0f0f0', borderRadius: 8, background: '#fff', padding: 8, overflow: 'auto',
      }}
    >
      <div style={{ display: 'flex', alignItems: 'center', justifyContent: 'space-between', gap: 4 }}>
        <Typography.Text strong style={{ fontSize: 13 }}>分组</Typography.Text>
        <span style={{ display: 'flex', gap: 2 }}>
          <Tooltip title="全部展开">
            <Button size="small" type="text" onClick={onExpandAll} disabled={collapsed.length === 0}>展开</Button>
          </Tooltip>
          <Tooltip title="全部折叠">
            <Button size="small" type="text" onClick={onCollapseAll} disabled={groups.length === 0}>折叠</Button>
          </Tooltip>
        </span>
      </div>
      {groups.length === 0 ? (
        <Typography.Text type="secondary" style={{ fontSize: 12 }}>画布上还没有便签</Typography.Text>
      ) : (
        groups.map((group) => {
          const isCollapsed = collapsedSet.has(group.tag)
          const label = group.tag === UNGROUPED ? '未分组' : group.tag
          return (
            <button
              key={group.tag || '__ungrouped'}
              type="button"
              onClick={() => onToggle(group.tag)}
              style={{
                display: 'flex', alignItems: 'center', gap: 6, width: '100%', textAlign: 'left',
                border: 'none', borderRadius: 6, padding: '4px 6px', cursor: 'pointer',
                background: isCollapsed ? '#fafafa' : '#f0f5ff',
                color: isCollapsed ? '#8c8c8c' : '#1d39c4',
              }}
            >
              {isCollapsed ? <EyeInvisibleOutlined /> : <EyeOutlined />}
              <span style={{ flex: 1, overflow: 'hidden', textOverflow: 'ellipsis', whiteSpace: 'nowrap', fontSize: 13 }}>
                {label}
              </span>
              <Typography.Text type="secondary" style={{ fontSize: 12 }}>{group.count}</Typography.Text>
            </button>
          )
        })
      )}
      <Typography.Text type="secondary" style={{ fontSize: 11, marginTop: 'auto' }}>
        折叠的分组会从画布上隐藏
      </Typography.Text>
    </div>
  )
}

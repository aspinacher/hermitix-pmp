import { useCallback, useEffect, useMemo, useRef, useState } from 'react'
import { Modal, Input, Empty, Typography, Tag } from 'antd'
import type { InputRef } from 'antd'
import { useNavigate } from 'react-router-dom'
import { SearchOutlined } from '@ant-design/icons'
import type { MenuItem } from '../api/types'

/**
 * 全局菜单搜索（⌘K / Ctrl+K 唤出）。
 *
 * <p>**为什么要有**：平台有 27 个插件、60+ 个配置键，且菜单带四级层级与 `workTypes` 显隐——
 * 「记得有个功能但记不起在哪个菜单下」是真实痛点。用户原话：「菜单应该也支持搜索」。</p>
 *
 * <p>**数据来源**：直接吃宿主已经装载的菜单清单（`contributed`，后端 `GET /plugins/menus` 的下发结果），
 * 不另建一份菜单索引——否则菜单一改，索引就漂移。</p>
 *
 * <p><b>搜什么</b>：菜单标题、路由路径、所属分组（父级链）。
 * <b>不搜</b>：业务数据（那是列表页自己的搜索框）。</p>
 */

/** 一条可跳转的菜单记录（拍平成叶子 + 记下所属分组链）。 */
interface NavEntry {
  key: string
  title: string
  path: string
  /** 所属分组链，如「平台管理 › 运维中心」——用于结果里说明这条在哪 */
  group: string
  icon?: string
}

interface Props {
  /** 后端下发的插件菜单（已按权限过滤） */
  menus: MenuItem[]
  /**
   * 宿主**内置**菜单（首页 / 项目管理 / 系统设置…）——它们不在 `/plugins/menus` 的下发里，
   * 若不并进来，⌘K 搜「首页」「系统设置」会永远搜不到。
   */
  builtinMenus: MenuItem[]
  /** 是否打开（**受控**：宿主是唯一真相源——顶栏按钮与快捷键都改它） */
  open: boolean
  /** 开合变化通知宿主（快捷键 esc 关闭也要让宿主知道，好同步按钮状态） */
  onOpenChange: (open: boolean) => void
}

/**
 * 目标是否「可编辑元素」：输入框 / 多行文本 / 富文本与代码编辑器的 contenteditable 宿主。
 *
 * 富文本（Vditor / ByteMD / Milkdown）与代码编辑器（Monaco）一般不暴露 textarea——它们把按键
 * 吞在 contenteditable 容器里，所以必须连 isContentEditable 一起判，否则在这些组件里 ⌘K 仍会被抢。
 */
function isEditable(target: EventTarget | null): boolean {
  if (!(target instanceof HTMLElement)) {
    return false
  }
  const tag = target.tagName
  return tag === 'INPUT' || tag === 'TEXTAREA' || tag === 'SELECT'
    || target.isContentEditable
}

/**
 * 把层级菜单拍平为「可跳转叶子 + 分组链」。
 *
 * <p>**父节点（无 path）不进结果**——点它不如点它的子项，列出来只会多个点不动的行。
 * 但父名会**作为子项的 group** 参与匹配，所以搜「运维中心」能带出它的三个子页
 * （用户要的是进那个分组，而不是一个空条目）。</p>
 */
function flatten(menus: MenuItem[]): NavEntry[] {
  const out: NavEntry[] = []
  const walk = (item: MenuItem, parents: string[]) => {
    const title = item.title ?? item.key
    const chain = [...parents, title]
    if (item.path) {
      out.push({
        key: item.key,
        title,
        path: item.path,
        group: parents.join(' › '),
        icon: item.icon,
      })
    }
    ;(item.children ?? []).forEach((child) => walk(child, chain))
  }
  menus.forEach((menu) => walk(menu, []))
  return out
}

export default function MenuSearch({ menus, builtinMenus, open, onOpenChange }: Props) {
  const navigate = useNavigate()
  // 完全受控：open 由宿主传入，所有开合都走 onOpenChange。
  // 快捷键与 esc 也通知宿主，宿主再传回新的 open——单向数据流，按钮高亮不会与模态框脱节。
  // 命名避开 window.open：叫 setOpen 会在某些上下文里撞上 DOM 的 open
  const requestOpen = useCallback((next: boolean) => onOpenChange(next), [onOpenChange])
  const [keyword, setKeyword] = useState('')
  const [active, setActive] = useState(0)
  // antd Input 的 ref 是 InputRef（不是原生 input 元素）：它有 input/nativeElement 两个字段
  const inputRef = useRef<InputRef>(null)

  // 内置菜单并入：否则「首页 / 系统设置」这些宿主入口搜不到
  const entries = useMemo(() => flatten([...builtinMenus, ...menus]), [builtinMenus, menus])

  const hits = useMemo(() => {
    const text = keyword.trim().toLowerCase()
    if (!text) {
      // 空关键字：给一批常用入口，避免打开是一片空
      return entries.slice(0, 8)
    }
    return entries
      .map((entry) => {
        const haystack = `${entry.title} ${entry.path} ${entry.group}`.toLowerCase()
        const at = haystack.indexOf(text)
        // 标题命中排在路径命中前面；同分则保持原顺序（稳定，不跳动）
        // 菜单项字段一律兜底：title / group 缺失时不至于把整个搜索打断
        const score = (entry.title ?? '').toLowerCase().includes(text) ? 0
          : (entry.group ?? '').toLowerCase().includes(text) ? 1 : 2
        return { entry, score, at }
      })
      .filter((hit) => hit.at >= 0)
      .sort((a, b) => a.score - b.score)
      .slice(0, 20)
      .map((hit) => hit.entry)
  }, [entries, keyword])

  // 快捷键：⌘K（mac）/ Ctrl+K（其它）。
  //
  // **必须在输入控件里让路**：用户在缺陷标题 / 富文本编辑器 / 代码编辑器里按 ⌘K 是常见操作
  // （Markdown 编辑器的快捷键表里就有它），全局抢走会让文本编辑变得不可用。
  // 判据用 event.target 是否是可编辑元素——这是 DOM 的事实，比枚举控件可靠。
  useEffect(() => {
    const onKeyDown = (event: KeyboardEvent) => {
      if (event.key === 'Escape') {
        requestOpen(false)
        return
      }
      // `event.key` 可能是 **undefined**——不是所有 keydown 都带 key（实测：真实中文输入法
      // 合成期间就会发出 key 为 undefined 的 keydown）。这是**挂在 window 上的全局监听**，
      // 一旦不兜底，用户在任何输入框敲中文都会抛 TypeError（页面顶部弹报错）。S-11 的根因。
      if ((event.key ?? '').toLowerCase() !== 'k' || !(event.metaKey || event.ctrlKey)) {
        return
      }
      if (isEditable(event.target)) {
        return // 让编辑器自己处理，不抢
      }
      event.preventDefault()
      requestOpen(true)
    }
    window.addEventListener('keydown', onKeyDown)
    return () => window.removeEventListener('keydown', onKeyDown)
  }, [])

  useEffect(() => {
    if (open) {
      setActive(0)
      setKeyword('')
      // 等 Modal 挂完再聚焦，否则拿到的是旧节点
      const timer = window.setTimeout(() => inputRef.current?.focus({ cursor: 'all' }), 0)
      return () => window.clearTimeout(timer)
    }
  }, [open])

  const go = useCallback((entry: NavEntry | undefined) => {
    if (!entry) {
      return
    }
    requestOpen(false)
    navigate(entry.path)
  }, [navigate, requestOpen])

  return (
    <Modal
      open={open}
      onCancel={() => requestOpen(false)}
      footer={null}
      width={560}
      title={null}
      styles={{ body: { padding: 0 } }}
      destroyOnHidden
    >
      <Input
        ref={inputRef}
        allowClear
        size="large"
        placeholder="搜菜单 / 页面（⌘K）"
        prefix={<SearchOutlined />}
        value={keyword}
        onChange={(event) => {
          setKeyword(event.target.value)
          setActive(0)
        }}
        onKeyDown={(event) => {
          if (hits.length === 0) {
            return
          }
          if (event.key === 'ArrowDown') {
            event.preventDefault()
            setActive((index) => (index + 1) % hits.length)
          } else if (event.key === 'ArrowUp') {
            event.preventDefault()
            setActive((index) => (index - 1 + hits.length) % hits.length)
          } else if (event.key === 'Enter') {
            event.preventDefault()
            go(hits[active])
          }
        }}
        style={{ border: 0, boxShadow: 'none' }}
      />

      <div style={{ maxHeight: 320, overflowY: 'auto', borderTop: '1px solid rgba(0,0,0,0.06)' }}>
        {hits.length === 0 ? (
          <Empty
            image={null}
            description={`没有匹配「${keyword}」的菜单`}
            style={{ padding: 24 }}
          />
        ) : (
          hits.map((entry, index) => (
            <div
              key={entry.key}
              onMouseEnter={() => setActive(index)}
              onClick={() => go(entry)}
              style={{
                display: 'flex', alignItems: 'center', gap: 8,
                padding: '10px 16px', cursor: 'pointer',
                background: index === active ? 'rgba(0,0,0,0.04)' : 'transparent',
              }}
            >
              <Typography.Text strong style={{ flex: '0 0 auto' }}>{entry.title}</Typography.Text>
              {entry.group && <Tag style={{ marginInlineEnd: 0 }}>{entry.group}</Tag>}
              <Typography.Text type="secondary" style={{ flex: 1, textAlign: 'right', fontSize: 12 }}>
                {entry.path}
              </Typography.Text>
            </div>
          ))
        )}
      </div>

      <div style={{
        display: 'flex', gap: 16, padding: '8px 16px',
        borderTop: '1px solid rgba(0,0,0,0.06)',
        fontSize: 12, color: 'rgba(0,0,0,0.45)',
      }}>
        <span>↑↓ 选择</span>
        <span>↵ 打开</span>
        <span>esc 关闭</span>
      </div>
    </Modal>
  )
}

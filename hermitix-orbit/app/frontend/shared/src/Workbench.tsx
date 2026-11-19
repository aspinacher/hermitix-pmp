import type { MouseEvent, ReactNode } from 'react'
import { theme } from 'antd'

/**
 * 工作台外壳（S-98b W1，25 册 §7.3）：把挡板脚本 IDE 的**布局骨架**一般化为公共件——
 * 外框 + 标题栏行（槽） + 主体（左栏槽 + 右编辑列：标签栏 / 状态面板槽 / 编辑器槽）+ 状态栏行（槽）。
 *
 * <p>「能力进平台、数据留域」：外壳与标签栏归平台；**域只投喂槽内容**——标题栏整行、
 * 左栏（含域自己的右键菜单 Dropdown）、标签数据、状态面板、编辑器（含域的空白右键菜单）、
 * 状态栏整行。Monaco 本体用同包 {@link CodeEditor}，由域渲染进 editor 槽。</p>
 *
 * <p>**等价重构**（W1）：布局 DOM 与抽取前的 MockScriptIde 逐 div 一致，e2e 布局回归钉住。</p>
 */
export interface WorkbenchTab {
  key: string
  label: string
  dirty?: boolean
}

export interface WorkbenchProps {
  /** 标题栏整行（域自绘：实例上下文 + 分组动作）。 */
  header: ReactNode
  /** 左栏内容（域自绘：树 + 域的右键菜单 Dropdown；样式由外壳给）。 */
  sidebar: ReactNode
  sidebarWidth?: number
  tabs: WorkbenchTab[]
  activeKey: string | null
  onSelectTab: (key: string) => void
  onCloseTab: (key: string) => void
  /** 标签栏空白处双击（VS Code 习惯：双击空白新建）；外壳已滤掉落在标签上的双击。 */
  onTabBarDoubleClick?: (event: MouseEvent) => void
  /** 标签栏下的域状态面板（如挡板的实例状态两条线）。 */
  statusPanel?: ReactNode
  /** 编辑器区内容（域渲染 CodeEditor 或空态；含域的空白右键 Dropdown）。 */
  editor: ReactNode
  /** 状态栏整行（域自绘）。 */
  statusBar: ReactNode
  /** 弹窗等附加内容（渲染在外框内、状态栏后）。 */
  children?: ReactNode
}

export function Workbench({
  header, sidebar, sidebarWidth = 260, tabs, activeKey, onSelectTab, onCloseTab,
  onTabBarDoubleClick, statusPanel, editor, statusBar, children,
}: WorkbenchProps) {
  const { token } = theme.useToken()
  return (
    <div style={{
      display: 'flex', flexDirection: 'column', flex: 1, minHeight: 0,
      background: token.colorBgContainer, border: `1px solid ${token.colorBorderSecondary}`,
      borderRadius: token.borderRadiusLG, overflow: 'hidden',
    }}>
      {/* 标题栏：槽（域自绘——实例上下文进标题是域语义） */}
      <div style={{
        display: 'flex', alignItems: 'center', gap: 8, padding: '8px 12px',
        borderBottom: `1px solid ${token.colorBorderSecondary}`, flexWrap: 'wrap', rowGap: 6,
      }}>
        {header}
      </div>

      {/* 主体：左栏槽 + 右编辑列 */}
      <div style={{ display: 'flex', flex: 1, minHeight: 0 }}>
        {sidebar}
        <div style={{ flex: 1, display: 'flex', flexDirection: 'column', minWidth: 0 }}>
          {/* 标签栏。双击空白处 = 域动作（VS Code 习惯）：点在标签之间的空隙才算 */}
          <div
            onDoubleClick={(event) => {
              if ((event.target as HTMLElement).closest('[data-ide-tab]')) return
              onTabBarDoubleClick?.(event)
            }}
            style={{
              display: 'flex', overflowX: 'auto',
              borderBottom: `1px solid ${token.colorBorderSecondary}`, background: token.colorFillQuaternary,
            }}
          >
            {tabs.map((tab) => {
              const isActive = activeKey === tab.key
              return (
                <div key={tab.key} data-ide-tab={tab.key}
                  onClick={() => onSelectTab(tab.key)}
                  style={{
                    display: 'flex', alignItems: 'center', gap: 6, padding: '5px 12px', fontSize: 12,
                    cursor: 'pointer', whiteSpace: 'nowrap',
                    background: isActive ? token.colorBgContainer : 'transparent',
                    borderBottom: isActive ? `2px solid ${token.colorPrimary}` : '2px solid transparent',
                    color: isActive ? token.colorText : token.colorTextSecondary,
                  }}
                >
                  {tab.label}{tab.dirty ? ' •' : ''}
                  <span onClick={(event) => { event.stopPropagation(); onCloseTab(tab.key) }}
                    style={{ color: token.colorTextTertiary }}>×</span>
                </div>
              )
            })}
          </div>

          {statusPanel}
          {editor}
        </div>
      </div>

      {/* 状态栏：槽 */}
      <div style={{
        display: 'flex', alignItems: 'center', gap: 12, padding: '4px 12px', fontSize: 12,
        borderTop: `1px solid ${token.colorBorderSecondary}`,
        background: token.colorFillQuaternary, color: token.colorTextSecondary,
      }}>
        {statusBar}
      </div>

      {children}
    </div>
  )
}

import { useEffect, useState } from 'react'
import { Button, Dropdown, Empty, Modal, Popconfirm, Space, Table, Tag, Typography, message } from 'antd'
import type { MenuProps } from 'antd'
import {
  BgColorsOutlined, CheckOutlined, DownOutlined, FileTextOutlined, SettingOutlined, ZoomInOutlined,
  ZoomOutOutlined,
} from '@ant-design/icons'
import { showError } from '@hermitix-orbit/plugin-ui'

/**
 * 「JMX 脚本编辑器」的**选项**（对应 JMeter 的菜单栏「选项」）——这些是**编辑器自己的偏好**，不是脚本内容：
 *
 * <table>
 *   <tr><td>JMeter</td><td>这里</td></tr>
 *   <tr><td>外观 ▸</td><td>编辑器主题：跟随系统 / 浅色 / 深色（只看编辑器，不动平台主题）</td></tr>
 *   <tr><td>日志查看</td><td><b>脚本版本历史</b>——我们的「脚本日志」就是版本链（每次结构调整存一版，可回滚）</td></tr>
 *   <tr><td>日志级别 ▸</td><td><b>校验结果的级别过滤</b>（OFF / ERROR / WARN / INFO / DEBUG）</td></tr>
 *   <tr><td>SSL 管理器</td><td>在脚本里**定位或创建** `Keystore Configuration`（SSL 证书配置）</td></tr>
 *   <tr><td>全部折叠 / 全部展开</td><td>元件树的全折叠 / 全展开</td></tr>
 *   <tr><td>放大 / 缩小</td><td>编辑器字号（12–18）</td></tr>
 *   <tr><td>运行前自动保存</td><td>调试前自动保存当前元件未落的改动（默认开）</td></tr>
 *   <tr><td>选择语言 ▸</td><td>**未做**：平台界面为中文单语，元件标签的英文名要一整张对照表，按需再加</td></tr>
 * </table>
 *
 * <p>偏好按**本机**记住（localStorage），不随脚本走——换台机器是另一套，这与 JMeter 的选项语义一致。</p>
 */

/** 诊断的级别过滤档位（JMeter 日志级别的同一套词） */
export type LogLevel = 'OFF' | 'ERROR' | 'WARN' | 'INFO' | 'DEBUG'

export interface ScriptEditorPrefs {
  /** 编辑器主题：跟随系统 / 浅色 / 深色 */
  theme: 'system' | 'light' | 'dark'
  /** 校验结果的级别过滤 */
  logLevel: LogLevel
  /** 编辑器字号（元件树与属性面板） */
  fontSize: number
  /** 调试 / 执行前自动保存未落的改动 */
  autoSaveBeforeRun: boolean
}

export const DEFAULT_PREFS: ScriptEditorPrefs = {
  theme: 'system', logLevel: 'INFO', fontSize: 13, autoSaveBeforeRun: true,
}

/** 字号范围（太小看不清、太大一屏放不下几个元件） */
export const MIN_FONT_SIZE = 12
export const MAX_FONT_SIZE = 18

const STORAGE_KEY = 'hermitix-orbit.perf.editor.prefs'

/** 编辑器偏好：读本机存的一份；改动即写回。 */
export function useEditorPrefs(): [ScriptEditorPrefs, (patch: Partial<ScriptEditorPrefs>) => void] {
  const [prefs, setPrefs] = useState<ScriptEditorPrefs>(() => {
    try {
      const raw = localStorage.getItem(STORAGE_KEY)
      return raw ? { ...DEFAULT_PREFS, ...(JSON.parse(raw) as Partial<ScriptEditorPrefs>) } : DEFAULT_PREFS
    } catch {
      return DEFAULT_PREFS
    }
  })
  useEffect(() => {
    localStorage.setItem(STORAGE_KEY, JSON.stringify(prefs))
  }, [prefs])
  return [prefs, (patch) => setPrefs((prev) => ({ ...prev, ...patch }))]
}

/** 「跟随系统」时解析出实际主题；浅色 / 深色直接用。 */
export function useResolvedTheme(pref: ScriptEditorPrefs['theme']): 'light' | 'dark' {
  const [systemDark, setSystemDark] = useState(
    () => typeof window !== 'undefined' && !!window.matchMedia?.('(prefers-color-scheme: dark)').matches,
  )
  useEffect(() => {
    const media = window.matchMedia?.('(prefers-color-scheme: dark)')
    if (!media) {
      return
    }
    const listener = (event: MediaQueryListEvent) => setSystemDark(event.matches)
    media.addEventListener('change', listener)
    return () => media.removeEventListener('change', listener)
  }, [])
  if (pref === 'system') {
    return systemDark ? 'dark' : 'light'
  }
  return pref
}

/** 编辑器配色（我们自己的那几块内联样式用；antd 组件由 ConfigProvider 的暗色算法接管）。 */
export function editorPalette(dark: boolean) {
  return dark
    ? { canvas: '#141414', panel: '#1f1f1f', border: '#303030', muted: '#8c8c8c' }
    : { canvas: '#fafafa', panel: '#fff', border: '#f0f0f0', muted: '#8c8c8c' }
}

/**
 * 按「日志级别」过滤校验结果：级别越低越啰嗦。
 * `OFF` = 不显示校验；`ERROR` 只看错误；`WARN` 加警告；`INFO` 及以上全看。
 */
export function filterDiagnostics<T extends { level: string }>(items: T[] | null, level: LogLevel): T[] | null {
  if (items === null) {
    return null
  }
  const keep = level === 'ERROR' ? ['error']
    : level === 'WARN' ? ['error', 'warn']
      : ['error', 'warn', 'info']
  if (level === 'OFF') {
    return []
  }
  return items.filter((item) => keep.includes(item.level === 'warning' ? 'warn' : item.level))
}

/** 菜单项：勾选态用 ✓ 前缀（比 antd 的 selectedKeys 在嵌套子菜单里更直观）。 */
function item(label: string, active: boolean, key: string, onClick: () => void) {
  return {
    key,
    label: active ? <Space size={6}><CheckOutlined />{label}</Space> : <span style={{ paddingInlineStart: 22 }}>{label}</span>,
    onClick,
  }
}

export interface ScriptVersionRow {
  id: number; version: number; filename?: string; note?: string; creator?: string; createTime?: string
}

/** 「选项」下拉（放在编辑器标题栏，对应 JMeter 的菜单栏）。 */
export function ScriptEditorOptionsMenu({
  prefs, onChange, onExpandAll, onCollapseAll, onVersions, onSslManager,
}: {
  prefs: ScriptEditorPrefs
  onChange: (patch: Partial<ScriptEditorPrefs>) => void
  onExpandAll: () => void
  onCollapseAll: () => void
  onVersions: () => void
  onSslManager: () => void
}) {
  const zoom = (delta: number) => onChange({
    fontSize: Math.min(MAX_FONT_SIZE, Math.max(MIN_FONT_SIZE, prefs.fontSize + delta)),
  })
  const items: NonNullable<MenuProps['items']> = [
    {
      key: 'appearance',
      icon: <BgColorsOutlined />,
      label: '外观',
      children: [
        item('跟随系统', prefs.theme === 'system', 'theme-system', () => onChange({ theme: 'system' })),
        item('浅色', prefs.theme === 'light', 'theme-light', () => onChange({ theme: 'light' })),
        item('深色', prefs.theme === 'dark', 'theme-dark', () => onChange({ theme: 'dark' })),
      ],
    },
    { key: 'versions', icon: <FileTextOutlined />, label: '日志查看（脚本版本）', onClick: onVersions },
    {
      key: 'level',
      label: '日志级别（校验结果的级别）',
      children: (['OFF', 'ERROR', 'WARN', 'INFO', 'DEBUG'] as LogLevel[]).map((level) =>
        item(level, prefs.logLevel === level, `level-${level}`, () => onChange({ logLevel: level }))),
    },
    { key: 'ssl', icon: <SettingOutlined />, label: 'SSL 管理器（Keystore 元件）', onClick: onSslManager },
    { type: 'divider' },
    { key: 'expand', label: '全部展开', onClick: onExpandAll },
    { key: 'collapse', label: '全部折叠', onClick: onCollapseAll },
    { type: 'divider' },
    { key: 'zoom-in', icon: <ZoomInOutlined />, label: `放大（当前 ${prefs.fontSize}px）`, onClick: () => zoom(1) },
    { key: 'zoom-out', icon: <ZoomOutOutlined />, label: '缩小', onClick: () => zoom(-1) },
    { type: 'divider' },
    item('运行前自动保存', prefs.autoSaveBeforeRun, 'autosave',
      () => onChange({ autoSaveBeforeRun: !prefs.autoSaveBeforeRun })),
  ]
  return (
    <Dropdown menu={{ items }} trigger={['click']}>
      <Button size="small" icon={<SettingOutlined />}>
        选项 <DownOutlined style={{ fontSize: 10 }} />
      </Button>
    </Dropdown>
  )
}

/** 「日志查看」= 脚本版本历史：逐版列出，可回滚（回滚本身也是一次追加，不删历史）。 */
export function ScriptVersionHistory({
  open, versions, current, onClose, onRestore,
}: {
  open: boolean
  versions: ScriptVersionRow[]
  /** 当前生效的版本号（回滚到它自己是空操作，按钮禁掉） */
  current?: number
  onClose: () => void
  onRestore: (row: ScriptVersionRow) => Promise<void>
}) {
  const [busy, setBusy] = useState<number | null>(null)
  return (
    <Modal
      title="脚本版本历史"
      open={open}
      onCancel={onClose}
      footer={<Button onClick={onClose}>关闭</Button>}
      width={720}
      destroyOnHidden
    >
      <Typography.Text type="secondary" style={{ display: 'block', marginBottom: 12 }}>
        每次结构调整（右键添加 / 删除 / 移动…）与属性保存都会存一版；回滚是**再存一版**，历史不删。
      </Typography.Text>
      {versions.length === 0 ? (
        <Empty image={Empty.PRESENTED_IMAGE_SIMPLE} description="还没有脚本版本" />
      ) : (
        <Table
          size="small"
          rowKey="id"
          dataSource={[...versions].sort((a, b) => b.version - a.version)}
          pagination={false}
          scroll={{ y: 360 }}
          columns={[
            {
              title: '版本', dataIndex: 'version', width: 90,
              render: (value: number) => <Tag color={value === current ? 'blue' : undefined}>v{value}</Tag>,
            },
            { title: '时间', dataIndex: 'createTime', width: 180, render: (value?: string) => value || '—' },
            { title: '创建人', dataIndex: 'creator', width: 120, render: (value?: string) => value || '—' },
            { title: '说明', dataIndex: 'note', render: (value?: string) => value || '—' },
            {
              title: '操作', key: 'action', width: 100,
              render: (_: unknown, row: ScriptVersionRow) => (
                <Popconfirm title={`回滚到 v${row.version}？`} disabled={row.version === current}
                  onConfirm={async () => {
                    setBusy(row.id)
                    try {
                      await onRestore(row)
                      message.success(`已回滚到 v${row.version}`)
                    } catch (cause) {
                      showError(cause)
                    } finally {
                      setBusy(null)
                    }
                  }}>
                  <Button type="link" disabled={row.version === current} loading={busy === row.id}>回滚</Button>
                </Popconfirm>
              ),
            },
          ]}
        />
      )}
    </Modal>
  )
}

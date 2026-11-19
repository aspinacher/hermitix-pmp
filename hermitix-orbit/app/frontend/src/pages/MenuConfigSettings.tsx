import { useEffect, useState } from 'react'
import { Button, Card, Input, message, Popconfirm, Space, Switch, Typography } from 'antd'
import { RedoOutlined, SaveOutlined } from '@ant-design/icons'
import { http } from '../api/http'
import { showError } from '@hermitix-orbit/plugin-ui'

/**
 * **菜单配置**（S-50）：对插件清单贡献的菜单做平台级微调——改名、换图标、调顺序、隐藏。
 *
 *  <p>后端 `GET/PUT /api/v1/menu-config` + `POST /menu-config/reset` 已有（S-50 登记：API 有、入口缺）。
 *  本页就是那个入口。只存**覆盖值**：清掉覆盖就回到插件清单默认，不会出现
 *  「插件升级了菜单、库里压着旧名字」的漂移。</p>
 */
interface MenuNode {
  key: string
  title: string
  icon?: string
  order?: number
  visible?: boolean
  children?: MenuNode[]
}

export default function MenuConfigSettings() {
  const [menus, setMenus] = useState<MenuNode[]>([])
  const [loading, setLoading] = useState(true)
  const [saving, setSaving] = useState(false)

  async function load() {
    setLoading(true)
    try {
      setMenus(await http.get<MenuNode[]>('/api/v1/menu-config'))
    } catch (cause) {
      showError(cause)
    } finally {
      setLoading(false)
    }
  }

  useEffect(() => { void load() }, [])

  function update(nodes: MenuNode[], key: string, patch: Partial<MenuNode>): MenuNode[] {
    return nodes.map((node) => {
      if (node.key === key) return { ...node, ...patch }
      if (node.children) return { ...node, children: update(node.children, key, patch) }
      return node
    })
  }

  async function save() {
    setSaving(true)
    try {
      setMenus(await http.put<MenuNode[]>('/api/v1/menu-config', menus))
      message.success('菜单配置已保存')
    } catch (cause) {
      showError(cause)
    } finally {
      setSaving(false)
    }
  }

  async function reset() {
    setSaving(true)
    try {
      setMenus(await http.post<MenuNode[]>('/api/v1/menu-config/reset', {}))
      message.success('已恢复默认')
    } catch (cause) {
      showError(cause)
    } finally {
      setSaving(false)
    }
  }

  function renderNodes(nodes: MenuNode[], depth = 0): React.ReactNode[] {
    return nodes.flatMap((node) => [
      <div key={node.key} style={{ display: 'flex', alignItems: 'center', gap: 8,
        paddingLeft: depth * 24, marginBottom: 4 }}>
        <Input value={node.title} style={{ width: 180 }}
          onChange={(e) => setMenus((prev) => update(prev, node.key, { title: e.target.value }))} />
        <Input value={node.icon} placeholder='图标' style={{ width: 160 }}
          onChange={(e) => setMenus((prev) => update(prev, node.key, { icon: e.target.value }))} />
        <Input type='number' value={node.order ?? 0} style={{ width: 72 }}
          onChange={(e) => setMenus((prev) => update(prev, node.key, { order: Number(e.target.value) }))} />
        <Switch checked={node.visible !== false} size='small'
          onChange={(v) => setMenus((prev) => update(prev, node.key, { visible: v }))} />
        <Typography.Text type='secondary' style={{ fontSize: 12 }}>{node.key}</Typography.Text>
      </div>,
      ...(node.children ? renderNodes(node.children, depth + 1) : []),
    ])
  }

  return (
    <Card title='菜单配置' extra={(
      <Space>
        <Popconfirm title='恢复默认将清除全部覆盖值，确认？' onConfirm={reset}>
          <Button icon={<RedoOutlined />}>恢复默认</Button>
        </Popconfirm>
        <Button type='primary' icon={<SaveOutlined />} loading={saving} onClick={save}>保存</Button>
      </Space>
    )}>
      <Typography.Paragraph type='secondary' style={{ fontSize: 12 }}>
        只存覆盖值：清掉覆盖回到插件清单默认。隐藏的菜单不在导航中出现（但配置页能看到）。
      </Typography.Paragraph>
      {loading ? <Typography.Text>加载中…</Typography.Text> : renderNodes(menus)}
    </Card>
  )
}

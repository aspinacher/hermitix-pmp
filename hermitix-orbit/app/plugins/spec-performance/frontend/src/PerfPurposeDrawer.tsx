import { useCallback, useEffect, useState } from 'react'
import { Button, Drawer, Form, Input, List, Modal, Popconfirm, Space, Tabs, Tag, Typography, message } from 'antd'
import type { PluginPageProps } from '@hermitix-orbit/plugin-ui'
import { showError } from '@hermitix-orbit/plugin-ui'

/** 项目的测试目的（/test-purposes，S-100）；库行同形（S-228）。 */
export interface TestPurpose {
  id: number
  name: string
  description?: string
  orderIndex?: number
  /** 从库复制来的行带来源 id（只作追溯；空 = 项目自定义），S-228 */
  libraryId?: number
}

type Http = PluginPageProps['http']

/**
 * **测试目的管理**抽屉（S-100；S-138 从「脚本设计」页移到「测试编排」页；S-228 加「平台库」页签）。
 *
 * <p><b>本项目</b>页签：维护本项目的测试目的字典（增 / 改 / 删）——每个项目一套，首次打开自动生成默认清单。</p>
 *
 * <p><b>平台库</b>页签（S-228）：平台级测试目的清单（global-test-purposes），项目从库里**复制**成
 * 项目行——复制不是引用（库行改名会连带所有项目）。库的新增 / 编辑 / 删除仅平台管理员可见
 * （purpose:manage:platform）；「复制到本项目」对有 scenario:manage 的项目成员开放。</p>
 */
export default function PerfPurposeDrawer({ http, open, onClose }: {
  http: Http
  open: boolean
  onClose: () => void
}) {
  // 从库复制后「本项目」页签要能看到新副本：用刷新键让项目清单重拉（Tab 面板挂载后不自动重载）。
  const [projectRefresh, setProjectRefresh] = useState(0)
  return (
    <Drawer title="测试目的" open={open} onClose={onClose} width={480}>
      <Tabs
        items={[
          { key: 'project', label: '本项目', children: <ProjectTab http={http} refreshKey={projectRefresh} /> },
          { key: 'library', label: '平台库', children: <LibraryTab http={http} onImported={() => setProjectRefresh((n) => n + 1)} /> },
        ]}
      />
    </Drawer>
  )
}

// ── 本项目：字典 CRUD（S-100 原样迁移） ──────────────────────────────

function ProjectTab({ http, refreshKey }: { http: Http; refreshKey: number }) {
  const [items, setItems] = useState<TestPurpose[]>([])
  const [loading, setLoading] = useState(false)
  const [name, setName] = useState('')
  const [description, setDescription] = useState('')
  const [saving, setSaving] = useState(false)
  const [editing, setEditing] = useState<TestPurpose | null>(null)

  const load = useCallback(async () => {
    setLoading(true)
    try {
      setItems(await http.get<TestPurpose[]>('/api/v1/test-purposes') ?? [])
    } catch (cause) {
      showError(cause)
    } finally {
      setLoading(false)
    }
  }, [http])

  useEffect(() => { void load() }, [load, refreshKey])

  async function add() {
    const trimmed = name.trim()
    if (!trimmed) {
      message.warning('请填写测试目的名称')
      return
    }
    setSaving(true)
    try {
      await http.post('/api/v1/test-purposes', { name: trimmed, description: description || null })
      message.success('已新增')
      setName('')
      setDescription('')
      await load()
    } catch (cause) {
      showError(cause)
    } finally {
      setSaving(false)
    }
  }

  async function saveEdit(values: { name: string; description?: string }) {
    if (!editing) {
      return
    }
    setSaving(true)
    try {
      await http.put(`/api/v1/test-purposes/${editing.id}`,
        { name: values.name.trim(), description: values.description || null })
      message.success('已保存')
      setEditing(null)
      await load()
    } catch (cause) {
      showError(cause)
    } finally {
      setSaving(false)
    }
  }

  async function remove(item: TestPurpose) {
    try {
      await http.del(`/api/v1/test-purposes/${item.id}`)
      message.success('已删除')
      await load()
    } catch (cause) {
      showError(cause)
    }
  }

  return (
    <>
      <Typography.Paragraph type="secondary" style={{ fontSize: 12 }}>
        每个项目有自己的一套测试目的。编排新建 / 编辑时从这里挑。新建项目后首次打开本页会自动生成一份默认清单。
      </Typography.Paragraph>
      <Space orientation="vertical" style={{ width: '100%' }} size={8}>
        <Space.Compact style={{ width: '100%' }}>
          <Input placeholder="新增测试目的名称（如 稳定性测试）" value={name}
            onChange={(event) => setName(event.target.value)} onPressEnter={() => void add()} />
          <Button type="primary" loading={saving} onClick={() => void add()}>新增</Button>
        </Space.Compact>
        <Input placeholder="描述（可选）" value={description}
          onChange={(event) => setDescription(event.target.value)} onPressEnter={() => void add()} />
      </Space>
      <List
        style={{ marginTop: 12 }}
        loading={loading}
        bordered
        dataSource={items}
        locale={{ emptyText: '暂无测试目的' }}
        renderItem={(item) => (
          <List.Item
            actions={[
              <Button key="edit" type="link" onClick={() => setEditing(item)}>编辑</Button>,
              <Popconfirm key="del" title="删除该测试目的？" onConfirm={() => void remove(item)}>
                <Button type="link" danger>删除</Button>
              </Popconfirm>,
            ]}
          >
            <List.Item.Meta
              title={<span>{item.name}{item.libraryId != null && <Tag style={{ marginLeft: 8 }}>来自库</Tag>}</span>}
              description={item.description || undefined}
            />
          </List.Item>
        )}
      />

      <Modal
        title="编辑测试目的"
        open={editing != null}
        onCancel={() => setEditing(null)}
        confirmLoading={saving}
        onOk={() => { if (editing) { void saveEdit({ name: editing.name, description: editing.description }) } }}
        destroyOnHidden
      >
        {editing && (
          <Form layout="vertical">
            <Form.Item label="名称" required>
              <Input value={editing.name}
                onChange={(event) => setEditing({ ...editing, name: event.target.value })} />
            </Form.Item>
            <Form.Item label="描述">
              <Input value={editing.description}
                onChange={(event) => setEditing({ ...editing, description: event.target.value })} />
            </Form.Item>
          </Form>
        )}
      </Modal>
    </>
  )
}

// ── 平台库：库清单 + 从库复制 + 管理员维护（S-228） ──────────────────

function LibraryTab({ http, onImported }: { http: Http; onImported: () => void }) {
  const [items, setItems] = useState<TestPurpose[]>([])
  const [canManage, setCanManage] = useState(false)
  const [loading, setLoading] = useState(false)
  const [name, setName] = useState('')
  const [description, setDescription] = useState('')
  const [saving, setSaving] = useState(false)
  const [editing, setEditing] = useState<TestPurpose | null>(null)
  const [importing, setImporting] = useState<number | null>(null)

  const load = useCallback(async () => {
    setLoading(true)
    try {
      setItems(await http.get<TestPurpose[]>('/api/v1/global-test-purposes') ?? [])
      // 管理库的增删改只对平台管理员渲染（后端由 purpose:manage:platform 把门，前端只做显隐）
      const me = await http.get<{ roles?: string[] } | null>('/api/v1/auth/me')
      setCanManage(!!me && !!me.roles && me.roles.includes('ADMIN'))
    } catch (cause) {
      showError(cause)
    } finally {
      setLoading(false)
    }
  }, [http])

  useEffect(() => { void load() }, [load])

  /** 从库复制成项目行（幂等：项目已有同名自动跳过，后端返回 copied / skipped / missing）。 */
  async function importOne(item: TestPurpose) {
    setImporting(item.id)
    try {
      const res = await http.post<{ copied: number; skipped: number; missing: number[] }>(
        '/api/v1/test-purposes/import', { ids: [item.id] })
      if (res.copied > 0) {
        message.success(`已复制到本项目（${res.copied}）`)
        onImported()
      } else if (res.skipped > 0) {
        message.info('本项目已有同名测试目的，无需重复复制')
      } else {
        message.warning('该库行已不存在，刷新后重试')
      }
    } catch (cause) {
      showError(cause)
    } finally {
      setImporting(null)
    }
  }

  async function add() {
    const trimmed = name.trim()
    if (!trimmed) {
      message.warning('请填写测试目的名称')
      return
    }
    setSaving(true)
    try {
      await http.post('/api/v1/global-test-purposes', { name: trimmed, description: description || null })
      message.success('已加入库')
      setName('')
      setDescription('')
      await load()
    } catch (cause) {
      showError(cause)
    } finally {
      setSaving(false)
    }
  }

  async function saveEdit(values: { name: string; description?: string }) {
    if (!editing) {
      return
    }
    setSaving(true)
    try {
      await http.put(`/api/v1/global-test-purposes/${editing.id}`,
        { name: values.name.trim(), description: values.description || null })
      message.success('已保存')
      setEditing(null)
      await load()
    } catch (cause) {
      showError(cause)
    } finally {
      setSaving(false)
    }
  }

  async function remove(item: TestPurpose) {
    try {
      await http.del(`/api/v1/global-test-purposes/${item.id}`)
      message.success('已从库删除（不影响已复制到各项目的副本）')
      await load()
    } catch (cause) {
      showError(cause)
    }
  }

  return (
    <>
      <Typography.Paragraph type="secondary" style={{ fontSize: 12 }}>
        平台级测试目的清单：所有项目都能从这里把目的复制到自己的字典里（复制后项目自己维护，改库不影响已复制的）。
        {canManage ? '你是平台管理员，可维护库清单。' : '库清单由平台管理员维护。'}
      </Typography.Paragraph>
      {canManage && (
        <Space orientation="vertical" style={{ width: '100%' }} size={8}>
          <Space.Compact style={{ width: '100%' }}>
            <Input placeholder="新入库的测试目的名称" value={name}
              onChange={(event) => setName(event.target.value)} onPressEnter={() => void add()} />
            <Button type="primary" loading={saving} onClick={() => void add()}>入库名称</Button>
          </Space.Compact>
          <Input placeholder="描述（可选）" value={description}
            onChange={(event) => setDescription(event.target.value)} onPressEnter={() => void add()} />
        </Space>
      )}
      <List
        style={{ marginTop: 12 }}
        loading={loading}
        bordered
        dataSource={items}
        locale={{ emptyText: '库为空' }}
        renderItem={(item) => (
          <List.Item
            actions={[
              <Button key="copy" type="link" loading={importing === item.id}
                onClick={() => void importOne(item)}>复制到本项目</Button>,
              ...(canManage ? [
                <Button key="edit" type="link" onClick={() => setEditing(item)}>编辑</Button>,
                <Popconfirm key="del" title="从库里删除该测试目的？" onConfirm={() => void remove(item)}>
                  <Button type="link" danger>删除</Button>
                </Popconfirm>,
              ] : []),
            ]}
          >
            <List.Item.Meta
              title={item.name}
              description={item.description || undefined}
            />
          </List.Item>
        )}
      />

      <Modal
        title="编辑库中的测试目的"
        open={editing != null}
        onCancel={() => setEditing(null)}
        confirmLoading={saving}
        onOk={() => { if (editing) { void saveEdit({ name: editing.name, description: editing.description }) } }}
        destroyOnHidden
      >
        {editing && (
          <Form layout="vertical">
            <Form.Item label="名称" required>
              <Input value={editing.name}
                onChange={(event) => setEditing({ ...editing, name: event.target.value })} />
            </Form.Item>
            <Form.Item label="描述">
              <Input value={editing.description}
                onChange={(event) => setEditing({ ...editing, description: event.target.value })} />
            </Form.Item>
          </Form>
        )}
      </Modal>
    </>
  )
}

import { useCallback, useEffect, useMemo, useRef, useState } from 'react'
import { Button, Card, Empty, Input, Modal, Segmented, Space, Spin, Tag, Tooltip, Tree, Typography, message } from 'antd'
import type { DataNode } from 'antd/es/tree'
import type { TreeProps } from 'antd'
import {
  DeleteOutlined, FileAddOutlined, FileOutlined, FileTextOutlined, FolderAddOutlined, LinkOutlined,
  SaveOutlined, SearchOutlined,
} from '@ant-design/icons'
import type { PluginPageProps } from '@hermitix-orbit/plugin-ui'
import DocBody from './DocBody'
import { DOC_TYPES, docTypeLabel, type Doc, type DocNode } from './docTypes'
import { showError } from '@hermitix-orbit/plugin-ui'

/**
 * 项目文档工作区（路由 `/docs` 与 `/docs/:id`）：**左文档树 + 右编辑器**。
 *
 * <p>文档树是**思源式**的——每一级都是文档（文档下挂子文档），不再有独立的「文件夹」。
 * 三种查看方式（与便签墙同口径）：</p>
 * <ul>
 *   <li><b>个人</b>：只有本人可见可写（`/api/v1/me/docs…`）；</li>
 *   <li><b>当前类型</b>（= 当前工作类型）：当前项目 × 工作类型的团队文档（`…/docs…`）；</li>
 *   <li><b>当前项目</b>：本项目**各工作类型**的文档聚合，**只读**（`…/project-docs/tree`）。</li>
 * </ul>
 *
 * <p>新建只能落在「个人」或「当前工作类型」下。正文按类型换编辑器（Markdown / 表格 / 思维导图 / 问卷 / 流程图），
 * 保存在 `/docs/{id}`（个人走 `/me/docs/{id}`）。搜索时把命中的文档**平铺**列出，便于在成百篇里定位。</p>
 */
type Scope = 'personal' | 'type' | 'project'

/** 工作类型码 → 中文名（「当前项目」视图里标出每篇属于哪个类型）。 */
const WORK_TYPE_NAME: Record<string, string> = {
  functional: '功能', performance: '性能', automation: '自动化', security: '安全',
  frontend: '前端', chaos: '混沌', replay: '流量回放', precise: '精准',
}

/** 文档接口前缀：三个作用域是**三条路径**（权限点也不同）。 */
function docApi(scope: Scope): string {
  return scope === 'personal' ? '/api/v1/me/docs' : '/api/v1/docs'
}

function treeApi(scope: Scope): string {
  return scope === 'personal' ? '/api/v1/me/docs/tree'
    : scope === 'project' ? '/api/v1/project-docs/tree' : '/api/v1/docs/tree'
}

export default function DocWorkspace({ http, hasPermission, params }: PluginPageProps) {
  /** 三种查看方式各有权限点：个人 / 工作类型看 `doc:view`；「当前项目」看 `doc:view:project`。 */
  const canPersonal = hasPermission('doc:view')
  const canViewProject = hasPermission('doc:view:project')
  const [scope, setScope] = useState<Scope>(canPersonal ? 'personal' : 'type')

  const [rows, setRows] = useState<DocNode[]>([])
  const [loadingTree, setLoadingTree] = useState(false)
  const [keyword, setKeyword] = useState('')
  /** 展开的节点。`defaultExpandAll` 对**异步到达**的树数据不生效，所以加载后自己默认全展开。 */
  const [expandedKeys, setExpandedKeys] = useState<string[]>([])
  const [selectedId, setSelectedId] = useState<number | null>(null)
  const [doc, setDoc] = useState<Doc | null>(null)
  const [title, setTitle] = useState('')
  const [content, setContent] = useState('')
  const [loadingDoc, setLoadingDoc] = useState(false)
  const [saving, setSaving] = useState(false)
  const [dirty, setDirty] = useState(false)
  const [shareOpen, setShareOpen] = useState(false)
  const [shareToken, setShareToken] = useState<string | null>(null)
  const [sharing, setSharing] = useState(false)

  /**
   * 各作用域能否写：「当前项目」是只读聚合，恒不能写。
   * 增 / 改 / 删各一个权限点；**分享 / 移动**是子动作，接口仍要模块级 `doc:manage`。
   */
  const writable = scope !== 'project'
  const canCreate = writable && hasPermission('doc:create')
  const canEdit = writable && hasPermission('doc:edit')
  const canDelete = writable && hasPermission('doc:delete')
  /** 分享 / 拖拽移夹走的是子动作接口，仍用模块级 `doc:manage`。 */
  const manage = writable && hasPermission('doc:manage')

  /** 深链（`/docs/{id}`）挂着的文档 id；有它时不在树加载后自动选中第一行（免得盖掉深链）。 */
  const deepLinkId = Number(params.id)
  const hasDeepLink = Number.isFinite(deepLinkId) && deepLinkId > 0

  const loadTree = useCallback(async () => {
    setLoadingTree(true)
    try {
      const data = await http.get<DocNode[]>(treeApi(scope))
      setRows(data ?? [])
      setSelectedId((prev) => {
        if (prev !== null && (data ?? []).some((row) => row.id === prev)) {
          return prev
        }
        return hasDeepLink ? prev : (data?.[0]?.id ?? null)
      })
    } catch (cause) {
      showError(cause)
      setRows([])
    } finally {
      setLoadingTree(false)
    }
  }, [http, scope, hasDeepLink])

  useEffect(() => { void loadTree() }, [loadTree])
  // 树（重新）加载后默认展开「有子文档」的节点
  useEffect(() => {
    setExpandedKeys(rows
      .filter((row) => rows.some((child) => child.parentId === row.id))
      .map((row) => String(row.id)))
  }, [rows])

  /** 深链 `/docs/{id}` 时用来试作用域：三个作用域各试一次，能读到就说明这篇属于它。 */
  const scopeRef = useRef(scope)
  useEffect(() => { scopeRef.current = scope }, [scope])

  useEffect(() => {
    const id = Number(params.id)
    if (!Number.isFinite(id) || id <= 0) {
      return
    }
    let alive = true
    void (async () => {
      // 先当前作用域，再按 个人 → 工作类型 → 项目 的顺序试（深链通常指向工作类型文档）
      const candidates: Scope[] = ['personal', 'type', 'project']
        .filter((item): item is Scope => (item === 'personal' ? canPersonal : item === 'type'
          ? true : canViewProject))
        .sort((a, b) => (a === scopeRef.current ? -1 : b === scopeRef.current ? 1 : 0))
      for (const candidate of candidates) {
        try {
          await http.get(`${docApi(candidate)}/${id}`)
          if (!alive) {
            return
          }
          if (candidate !== scopeRef.current) {
            setScope(candidate)
          }
          setSelectedId(id)
          return
        } catch {
          // 换个作用域再试
        }
      }
    })()
    return () => { alive = false }
    // 只在深链 id 变化时跑一次（作用域由上面的 scopeRef 读，避免来回触发）
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [params.id])

  const loadDoc = useCallback(async (id: number) => {
    setLoadingDoc(true)
    try {
      const detail = await http.get<Doc>(`${docApi(scope)}/${id}`)
      setDoc(detail)
      setTitle(detail.title)
      setContent(detail.content ?? '')
      setDirty(false)
    } catch (cause) {
      showError(cause)
      setDoc(null)
    } finally {
      setLoadingDoc(false)
    }
  }, [http, scope])

  useEffect(() => {
    if (selectedId === null) {
      setDoc(null)
      return
    }
    void loadDoc(selectedId)
  }, [selectedId, loadDoc])

  /** 扁平行 → antd 树（含「当前项目」视图的类型后缀）；搜索时把命中的平铺列出。 */
  const treeData = useMemo<DataNode[]>(() => {
    const decorate = (row: DocNode) => (scope === 'project' && row.workType
      ? <Space size={4}><span>{row.title}</span>
          <Tag>{WORK_TYPE_NAME[row.workType] ?? row.workType}</Tag></Space>
      : row.title)
    if (keyword.trim()) {
      const needle = keyword.trim().toLowerCase()
      return rows.filter((row) => (row.title ?? '').toLowerCase().includes(needle)).map((row) => ({
        key: String(row.id), title: decorate(row), icon: <FileTextOutlined />, isLeaf: true,
      }))
    }
    const byParent = new Map<number, DocNode[]>()
    rows.forEach((row) => {
      const parent = row.parentId ?? 0
      byParent.set(parent, [...(byParent.get(parent) ?? []), row])
    })
    const build = (parent: number): DataNode[] => (byParent.get(parent) ?? []).map((row) => {
      const children = build(row.id)
      return {
        key: String(row.id),
        title: decorate(row),
        icon: children.length > 0 ? <FileOutlined /> : <FileTextOutlined />,
        children: children.length > 0 ? children : undefined,
      }
    })
    return build(0)
  }, [rows, keyword, scope])

  /** 拖拽移夹（H-18）：落在节点上 = 成为其子文档；落在间隙 = 与目标同级（用目标的父）。 */
  const onDrop: TreeProps['onDrop'] = async (info) => {
    const dragId = Number(info.dragNode.key)
    const dropId = Number(info.node.key)
    if (dragId === dropId) {
      return
    }
    const targetParent = info.dropToGap
      ? (rows.find((row) => row.id === dropId)?.parentId ?? null)
      : dropId
    if (targetParent === dragId) {
      return
    }
    try {
      await http.put(`${docApi(scope)}/${dragId}/move`, { parentId: targetParent })
      message.success('已移动文档')
      await loadTree()
    } catch (cause) {
      showError(cause)
    }
  }

  async function save() {
    if (!doc) {
      return
    }
    setSaving(true)
    try {
      await http.put(`${docApi(scope)}/${doc.id}`, { title: title.trim() || doc.title, content, kind: doc.kind })
      message.success('已保存')
      setDirty(false)
      setDoc({ ...doc, title, content })
      await loadTree()
    } catch (cause) {
      showError(cause)
    } finally {
      setSaving(false)
    }
  }

  /** 新建文档：`parentId` 为空即顶层；建好后直接选中它。 */
  async function createDoc(parentId: number | null) {
    let name = ''
    Modal.confirm({
      title: parentId === null ? '新建文档' : '新建子文档',
      content: <Input placeholder="文档标题" autoFocus onChange={(event) => { name = event.target.value }} />,
      okText: '创建', cancelText: '取消',
      onOk: async () => {
        if (!name.trim()) {
          message.warning('请填标题')
          return
        }
        try {
          const created = await http.post<{ id: number }>(docApi(scope), {
            title: name.trim(), kind: 'MARKDOWN', parentId,
            content: DOC_TYPES[0]?.defaultContent ?? '',
          })
          await loadTree()
          if (created?.id) {
            setSelectedId(created.id)
          }
        } catch (cause) {
          showError(cause)
        }
      },
    })
  }

  function removeDoc(target: DocNode) {
    Modal.confirm({
      title: '删除文档',
      content: `删除「${target.title}」？它的子文档会上提一级。`,
      okText: '删除', okButtonProps: { danger: true }, cancelText: '取消',
      onOk: async () => {
        try {
          await http.del(`${docApi(scope)}/${target.id}`)
          message.success('文档已删除')
          if (selectedId === target.id) {
            setSelectedId(null)
          }
          await loadTree()
        } catch (cause) {
          showError(cause)
        }
      },
    })
  }

  async function openShare() {
    if (!doc) {
      return
    }
    setShareOpen(true)
    setSharing(true)
    try {
      const res = await http.get<{ token: string | null }>(`/api/v1/docs/${doc.id}/share`)
      setShareToken(res?.token ?? null)
    } catch {
      setShareToken(null)
    } finally {
      setSharing(false)
    }
  }
  async function createShare() {
    if (!doc) {
      return
    }
    setSharing(true)
    try {
      const res = await http.post<{ token: string }>(`/api/v1/docs/${doc.id}/share`, {})
      setShareToken(res?.token ?? null)
    } catch (cause) {
      showError(cause)
    } finally {
      setSharing(false)
    }
  }
  async function revokeShare() {
    if (!doc) {
      return
    }
    setSharing(true)
    try {
      await http.del(`/api/v1/docs/${doc.id}/share`)
      setShareToken(null)
      message.success('已取消分享')
    } catch (cause) {
      showError(cause)
    } finally {
      setSharing(false)
    }
  }

  const selected = rows.find((row) => row.id === selectedId) ?? null
  const shareUrl = shareToken ? `${window.location.origin}/share/docs/${shareToken}` : ''
  const kind = doc?.kind ?? 'MARKDOWN'

  return (
    <div style={{ display: 'flex', gap: 16, alignItems: 'stretch', flex: 1, minHeight: 0 }}>
      {/* ByteMD 的根容器默认不撑满，这里显式给高度 */}
      <style>{'.bytemd{height:100%}'}</style>

      {/* 左：文档树（每一级都是文档） */}
      <Card
        size="small"
        style={{ width: 300, flexShrink: 0, display: 'flex', flexDirection: 'column' }}
        styles={{ body: { flex: 1, minHeight: 0, overflow: 'auto' } }}
        title={
          <Segmented
            size="small"
            value={scope}
            onChange={(value) => { setScope(value as Scope); setKeyword(''); setSelectedId(null) }}
            options={[
              ...(canPersonal ? [{ value: 'personal', label: '个人' }] : []),
              { value: 'type', label: '当前类型' },
              ...(canViewProject ? [{ value: 'project', label: '当前项目' }] : []),
            ]}
          />
        }
        extra={(canCreate || canDelete) && (
          <Space size={2}>
            <Tooltip title="新建顶层文档">
              <Button size="small" type="text" icon={<FileAddOutlined />} disabled={!canCreate}
                onClick={() => void createDoc(null)} />
            </Tooltip>
            <Tooltip title="在选中文档下新建子文档">
              <Button size="small" type="text" icon={<FolderAddOutlined />} disabled={!canCreate || !selected}
                onClick={() => void createDoc(selected?.id ?? null)} />
            </Tooltip>
            <Tooltip title="删除选中文档">
              <Button size="small" type="text" danger icon={<DeleteOutlined />} disabled={!canDelete || !selected}
                onClick={() => selected && removeDoc(selected)} />
            </Tooltip>
          </Space>
        )}
      >
        <Input
          allowClear
          prefix={<SearchOutlined />}
          placeholder="按标题过滤"
          style={{ marginBottom: 8 }}
          value={keyword}
          onChange={(event) => setKeyword(event.target.value)}
        />
        {loadingTree ? (
          <Spin style={{ display: 'block', marginTop: 24 }} />
        ) : treeData.length === 0 ? (
          <Empty
            image={Empty.PRESENTED_IMAGE_SIMPLE}
            description={keyword ? '没有匹配的文档' : scope === 'project' ? '本项目还没有文档' : '还没有文档'}
          />
        ) : (
          <Tree
            treeData={treeData}
            selectedKeys={selectedId === null ? [] : [String(selectedId)]}
            expandedKeys={expandedKeys}
            onExpand={(keys) => setExpandedKeys(keys.map(String))}
            blockNode
            showIcon
            // 拖拽移夹仅在可写作用域且非搜索态开放（搜索是平铺列表，拖拽语义混乱）
            draggable={manage && !keyword.trim() ? { icon: false } : false}
            onDrop={onDrop}
            onSelect={(keys) => setSelectedId(keys.length > 0 ? Number(keys[0]) : null)}
          />
        )}
      </Card>

      {/* 右：编辑器 */}
      <Card
        style={{ flex: 1, minWidth: 0, display: 'flex', flexDirection: 'column' }}
        styles={{ body: { flex: 1, minHeight: 0, display: 'flex', flexDirection: 'column' } }}
        title={doc ? docTypeLabel(kind) : '文档'}
        extra={doc && (canEdit || (manage && scope !== 'personal')) && (
          <Space>
            {canEdit && (
              <Tooltip title={dirty ? '有未保存的改动' : ''}>
                <Button type="primary" icon={<SaveOutlined />} loading={saving} onClick={() => void save()}>
                  保存{dirty ? ' *' : ''}
                </Button>
              </Tooltip>
            )}
            {manage && scope !== 'personal' && (
              <Button icon={<LinkOutlined />} onClick={() => void openShare()}>分享</Button>
            )}
          </Space>
        )}
      >
        {!doc ? (
          <Empty
            image={Empty.PRESENTED_IMAGE_SIMPLE}
            description={
              loadingDoc ? '加载中…'
                : scope === 'project'
                  ? '左边选一篇文档查看（「当前项目」是只读聚合）'
                  : '左边选一篇文档，或点右上角「新建顶层文档」'
            }
            style={{ marginTop: 48 }}
          />
        ) : (
          <div style={{ display: 'flex', flexDirection: 'column', flex: 1, minHeight: 0 }}>
            <Space style={{ marginBottom: 8, width: '100%' }} wrap>
              <Input
                value={title}
                onChange={(event) => { setTitle(event.target.value); setDirty(true) }}
                disabled={!canEdit}
                style={{ width: 360 }}
                placeholder="文档标题"
              />
              {selected?.workType && <Tag>{WORK_TYPE_NAME[selected.workType] ?? selected.workType}</Tag>}
              <Typography.Text type="secondary" style={{ fontSize: 12 }}>
                {doc.updateTime ? `更新于 ${doc.updateTime}` : ''}
              </Typography.Text>
            </Space>
            <div style={{ flex: 1, minHeight: 0 }}>
              <DocBody kind={kind} value={content} readOnly={!canEdit}
                onChange={(next) => { setContent(next); setDirty(true) }} />
            </div>
          </div>
        )}
      </Card>

      <Modal title="分享文档" open={shareOpen} footer={null} onCancel={() => setShareOpen(false)} destroyOnHidden>
        <Space orientation="vertical" size={12} style={{ display: 'flex' }}>
          <Typography.Text type="secondary">
            生成一个链接，无需登录即可只读查看这篇文档；取消分享后链接立即失效。个人文档不支持分享。
          </Typography.Text>
          {shareToken ? (
            <>
              <Space.Compact style={{ width: '100%' }}>
                <Input readOnly value={shareUrl} onFocus={(event) => event.target.select()} />
                <Button onClick={() => {
                  void navigator.clipboard.writeText(shareUrl).then(() => message.success('链接已复制'))
                }}>复制</Button>
              </Space.Compact>
              <Space>
                <Button danger loading={sharing} onClick={() => void revokeShare()}>取消分享</Button>
                <Button loading={sharing} onClick={() => void createShare()}>重新生成</Button>
              </Space>
            </>
          ) : (
            <Button type="primary" loading={sharing} onClick={() => void createShare()}>生成分享链接</Button>
          )}
        </Space>
      </Modal>
    </div>
  )
}

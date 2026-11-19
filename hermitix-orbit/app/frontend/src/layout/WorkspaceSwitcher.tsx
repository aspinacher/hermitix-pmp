import { useCallback, useEffect, useRef, useState } from 'react'
import { Button, Checkbox, Popover, Select, Space, Typography } from 'antd'
import { AppstoreOutlined } from '@ant-design/icons'
import { http } from '../api/http'
import { useProject } from '../project/ProjectContext'
import type { MyProject, PageData, SutSystem } from '../api/types'

/** 下拉一次取多少条（搜索按需向后端要，避免一次拉几千个系统/上万项目） */
const PAGE_SIZE = 20

/**
 * 页头工作空间切换器：**被测系统 → 项目 → 工作类型**（各单选）。
 *
 * <p>面向「系统过千、项目过万」：三个下拉都是**按需搜索**（输入关键词才去后端取前 N 条），
 * 而不是一次性加载全量。</p>
 *
 * <p><b>折叠形态（S-136）</b>：三个下拉常驻太占顶栏宽度，故收成**一个按钮**
 * （图标 + 当前项目名 · 工作类型），**鼠标悬停**才用 {@link Popover} 展开三个下拉——
 * 顶栏窄，需要时再展开。</p>
 */
export default function WorkspaceSwitcher({ variant = 'compact' }: { variant?: 'compact' | 'inline' }) {
  const { current, workType, workTypes, setProject, setWorkType } = useProject()
  const [systems, setSystems] = useState<SutSystem[]>([])
  const [projects, setProjects] = useState<MyProject[]>([])
  const [systemId, setSystemId] = useState<number | undefined>(current?.systemId)

  // 简易防抖：输入停顿 300ms 才发请求
  const timer = useRef<ReturnType<typeof setTimeout> | null>(null)
  const debounce = useCallback((fn: () => void) => {
    if (timer.current) {
      clearTimeout(timer.current)
    }
    timer.current = setTimeout(fn, 300)
  }, [])
  useEffect(() => () => { if (timer.current) clearTimeout(timer.current) }, [])

  const searchSystems = useCallback((keyword: string) => {
    debounce(() =>
      http
        .get<PageData<SutSystem>>('/api/v1/systems', { keyword: keyword || undefined, pageSize: PAGE_SIZE })
        .then((page) => setSystems(page.list ?? []))
        .catch(() => setSystems([])),
    )
  }, [debounce])

  // S-48 前端接线（随 S-45）：后端已支持 status 过滤与 sort（白名单）。
  // 默认**只看进行中**（25 册 workspace.hideClosed 默认 true 的口径）——勾「含已归档」才带上 ARCHIVED。
  const [showArchived, setShowArchived] = useState(false)
  const searchProjects = useCallback((keyword: string, forSystemId?: number) => {
    debounce(() =>
      http
        .get<PageData<MyProject>>('/api/v1/me/projects', {
          keyword: keyword || undefined,
          systemId: forSystemId || undefined,
          status: showArchived ? undefined : 'ACTIVE',
          sort: 'updated',
          pageSize: PAGE_SIZE,
        })
        .then((page) => setProjects(page.list ?? []))
        .catch(() => setProjects([])),
    )
  }, [debounce, showArchived])

  // 初次加载：系统取一页；项目按当前项目所属系统取一页，并把当前项目并入选项
  useEffect(() => {
    http
      .get<PageData<SutSystem>>('/api/v1/systems', { pageSize: PAGE_SIZE })
      .then((page) => setSystems(page.list ?? []))
      .catch(() => setSystems([]))
  }, [])
  useEffect(() => {
    http
      .get<PageData<MyProject>>('/api/v1/me/projects', {
        systemId: current?.systemId,
        status: showArchived ? undefined : 'ACTIVE',
        sort: 'updated',
        pageSize: PAGE_SIZE,
      })
      .then((page) => {
        const list = page.list ?? []
        setProjects(current && !list.some((p) => p.slug === current.slug) ? [current, ...list] : list)
      })
      .catch(() => setProjects(current ? [current] : []))
  }, [current?.systemId, current?.slug, showArchived])

  const projectOptions = projects.map((project) => ({
    value: project.slug,
    label: `${project.name}${project.systemName ? `（${project.systemName}）` : ''}`,
  }))

  const typeLabel = workTypes.find((type) => type.code === workType)?.name

  /** 折叠态按钮上的文字：当前项目名（截断）+ 工作类型 */
  const label = current?.name ?? '选择工作空间'

  const panel = (
    <Space orientation="vertical" size={10} style={{ width: 260 }}>
      <div>
        <Typography.Text type="secondary" style={{ fontSize: 12 }}>被测系统</Typography.Text>
        <Select
          size="small"
          style={{ width: '100%', marginTop: 4 }}
          placeholder="被测系统"
          allowClear
          showSearch
          filterOption={false}
          value={systemId}
          options={systems.map((system) => ({ value: system.id, label: system.name }))}
          onSearch={searchSystems}
          onOpenChange={(open) => { if (open) { searchSystems('') } }}
          onChange={(value?: number) => {
            setSystemId(value)
            searchProjects('', value)
            // 当前项目不属于新选的系统时清掉，避免张冠李戴
            if (current && value && current.systemId !== value) {
              setProject(null)
            }
          }}
        />
      </div>
      <div>
        <Space size={6}>
          <Typography.Text type="secondary" style={{ fontSize: 12 }}>项目</Typography.Text>
          {/* S-48 前端接线：默认只看进行中；勾上才把已归档项目带回来（25 册 hideClosed 口径） */}
          <Checkbox checked={showArchived} style={{ fontSize: 12 }}
            onChange={(e) => setShowArchived(e.target.checked)}>含已归档</Checkbox>
        </Space>
        <Select
          size="small"
          style={{ width: '100%', marginTop: 4 }}
          placeholder="选择项目"
          allowClear
          showSearch
          filterOption={false}
          value={current?.slug}
          options={projectOptions}
          onSearch={(keyword) => searchProjects(keyword, systemId)}
          onOpenChange={(open) => { if (open) { searchProjects('', systemId) } }}
          onChange={(slug?: string) => {
            const picked = projects.find((project) => project.slug === slug)
            setProject(picked ?? null)
          }}
        />
      </div>
      <div>
        <Typography.Text type="secondary" style={{ fontSize: 12 }}>工作类型</Typography.Text>
        <Select
          size="small"
          style={{ width: '100%', marginTop: 4 }}
          placeholder="工作类型"
          allowClear
          value={workType ?? undefined}
          options={workTypes.map((type) => ({ value: type.code, label: type.name }))}
          onChange={(value?: string) => setWorkType(value ?? null)}
        />
      </div>
    </Space>
  )

  // S-45：compact（折叠按钮+悬停展开，默认）/ inline（三下拉常驻顶栏）
  if (variant === 'inline') {
    return <Space size={4}>{panel}</Space>
  }
  return (
    <Popover content={panel} trigger="hover" placement="bottomRight" arrow={false}>
      <Button size="small" type="text" icon={<AppstoreOutlined />} title="切换工作空间">
        <span style={{ display: 'inline-block', maxWidth: 180, overflow: 'hidden', textOverflow: 'ellipsis', whiteSpace: 'nowrap', verticalAlign: 'bottom' }}>
          {label}{typeLabel ? ` · ${typeLabel}` : ''}
        </span>
      </Button>
    </Popover>
  )
}

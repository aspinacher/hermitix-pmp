import { createContext, useCallback, useContext, useEffect, useMemo, useState, type ReactNode } from 'react'
import { http } from '../api/http'
import { useAuth } from '../auth/AuthContext'
import type { MyProject } from '../api/types'

/**
 * 工作空间上下文：**当前项目 + 工作类型**。
 *
 * <p>为「系统过千、项目过万」而设计：上下文**只保存当前项目本身**（切换器与项目页各自按下拉搜索
 * 按需向后端要数据），不再一次性把可切换项目全拉进来。当前项目持久化在 `localStorage`，
 * 刷新后用 `GET /api/v1/projects/{slug}` 复核一次（项目被删/无权限则清空）。</p>
 */
interface WorkTypeOption { code: string; name: string; icon?: string; category?: string; entryPath?: string }

interface ProjectContextValue {
  /** 当前项目（含所属系统名与我的角色）；未选为 null */
  current: MyProject | null
  /** 当前工作类型（functional / performance / automation / security） */
  workType: string | null
  /** 工作类型取值集（S-86 P0 数据化：sys_work_type 真源；拉不到回落内置八项） */
  workTypes: WorkTypeOption[]
  /** 设定当前项目（直接给对象；传 null 表示清空） */
  setProject(project: MyProject | null): void
  setWorkType(type: string | null): void
}

/** 工作类型（切换器第三维）：与后端 ProjectResolver.WORK_TYPES 保持一致 */
export const WORK_TYPES = [
  { value: 'functional', label: '功能测试' },
  { value: 'performance', label: '性能测试' },
  { value: 'automation', label: '自动化测试' },
  { value: 'security', label: '安全测试' },
  { value: 'frontend', label: '前端测试' },
  { value: 'chaos', label: '混沌测试' },
  { value: 'replay', label: '流量回放' },
  { value: 'precise', label: '精准测试' },
] as const

const STORAGE_KEY = 'hermitix-orbit.workspace'

const ProjectContext = createContext<ProjectContextValue | null>(null)

interface Stored {
  project: MyProject | null
  workType: string | null
}

function loadStored(): Stored {
  try {
    const raw = localStorage.getItem(STORAGE_KEY)
    if (raw) {
      const parsed = JSON.parse(raw) as Partial<Stored>
      return { project: parsed.project ?? null, workType: parsed.workType ?? null }
    }
  } catch {
    // 忽略损坏的本地存储
  }
  return { project: null, workType: null }
}

export function ProjectProvider({ children }: { children: ReactNode }) {
  const { user, setProjectPermissions } = useAuth()
  const [stored, setStored] = useState<Stored>(loadStored)
  // 工作类型取值集（S-86 P0）：真源 sys_work_type；登录后拉一次，拉不到回落内置常量（离线可用）
  const [workTypes, setWorkTypes] = useState<WorkTypeOption[]>(
    WORK_TYPES.map((type) => ({ code: type.value, name: type.label })))

  useEffect(() => {
    if (!user) {
      return
    }
    http
      .get<WorkTypeOption[]>('/api/v1/work-types')
      .then((rows) => {
        if (rows && rows.length > 0) {
          setWorkTypes(rows)
        }
      })
      .catch(() => undefined)
  }, [user])

  useEffect(() => {
    localStorage.setItem(STORAGE_KEY, JSON.stringify(stored))
  }, [stored])

  // 登录后复核一次当前项目：项目被删 / 无权限则清空，避免带着失效的 slug 到处发请求
  useEffect(() => {
    const slug = stored.project?.slug
    if (!user || !slug) {
      return
    }
    http
      .get<MyProject>(`/api/v1/projects/${slug}`)
      .then((project) => setStored((prev) => ({ ...prev, project })))
      .catch(() => setStored((prev) => ({ ...prev, project: null })))
  }, [user, stored.project?.slug])

  // 切工作空间后刷新「我在本项目」的**项目角色权限点**，并入 hasPermission——
  // 有效权限 = 系统角色权限点 ∪ 项目角色权限点（见 AuthContext）。
  useEffect(() => {
    const slug = stored.project?.slug
    if (!user || !slug) {
      setProjectPermissions([])
      return
    }
    http
      .get<{ permissions?: string[] }>(`/api/v1/projects/${slug}/my-permissions`)
      .then((data) => setProjectPermissions(data?.permissions ?? []))
      .catch(() => setProjectPermissions([]))
  }, [user, stored.project?.slug, setProjectPermissions])

  // 选定了项目却没选工作类型时，默认第一个（业务数据按「项目 × 工作类型」隔离，必须有类型）
  useEffect(() => {
    if (stored.project && !stored.workType) {
      setStored((prev) => ({ ...prev, workType: WORK_TYPES[0].value }))
    }
  }, [stored.project, stored.workType])

  const setProject = useCallback((project: MyProject | null) => {
    setStored((prev) => ({ ...prev, project }))
  }, [])
  const setWorkType = useCallback((type: string | null) => {
    setStored((prev) => ({ ...prev, workType: type }))
  }, [])

  const value = useMemo<ProjectContextValue>(
    () => ({ current: stored.project, workType: stored.workType, workTypes, setProject, setWorkType }),
    [stored.project, stored.workType, workTypes, setProject, setWorkType],
  )
  return <ProjectContext.Provider value={value}>{children}</ProjectContext.Provider>
}

/** 取工作空间上下文；必须在 ProjectProvider 内使用 */
export function useProject(): ProjectContextValue {
  const value = useContext(ProjectContext)
  if (!value) {
    throw new Error('useProject 必须在 ProjectProvider 内使用')
  }
  return value
}

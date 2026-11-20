import { message } from 'antd'
import type {
  WorkbenchAction, WorkbenchAdapter, WorkbenchFile, WorkbenchFileGroup,
  WorkbenchInstance, WorkbenchStatusLine,
} from '@hermitix-orbit/plugin-ui'
import type { PageData, PluginPageProps } from '@hermitix-orbit/plugin-ui'

/**
 * 压测域适配器（S-98b W3）：WorkbenchAdapter 契约的 **perf 实现**。
 *
 * <p>instances=场景（scenarios）；每场景一个虚拟文件 `scenario.jmx`——
 * **JMX 本身是落库的可编辑源**（工作副本模型）：readFile=GET script、writeFile=PUT script
 * （ScriptGet/ScriptSave）；「提交版本」仍走既有 script/commit，不在工作台重复。</p>
 */

type Http = PluginPageProps['http']

/** 场景行（列表接口的最小面；engine 等域字段进 meta）。 */
interface ScenarioRow {
  id: number
  name: string
  description?: string
  engine?: string
  updateTime?: string
}

/** 工厂依赖：http + 权限（页面注入；适配器不感知 React）。 */
export interface PerfWorkbenchDeps {
  http: Http
  canManage: boolean
}

/** 场景 → 契约实例（engine 进 meta）。 */
function toInstance(row: ScenarioRow): WorkbenchInstance {
  return { id: row.id, name: row.name, meta: { engine: row.engine, updateTime: row.updateTime } }
}

/** 场景的虚拟文件：单一 `scenario.jmx`（组=场景自身）。 */
function filesOf(row: ScenarioRow): { groups: WorkbenchFileGroup[]; files: WorkbenchFile[] } {
  const group: WorkbenchFileGroup = { id: String(row.id), label: row.name, payload: row }
  return {
    groups: [group],
    files: [{ key: `s${row.id}-jmx`, groupId: group.id, groupLabel: row.name, kind: 'jmx', label: 'scenario.jmx' }],
  }
}

export function createPerfWorkbenchAdapter(deps: PerfWorkbenchDeps): WorkbenchAdapter {
  const { http } = deps
  return {
    domain: 'perf',

    listInstances: async () => {
      const page = await http.get<PageData<ScenarioRow>>('/api/v1/scenarios', { pageNum: 1, pageSize: 200 })
      const rows = page.list ?? []
      return rows.map(toInstance)
    },

    listFiles: async (instanceId) => {
      const detail = await http.get<ScenarioRow>(`/api/v1/scenarios/${Number(instanceId)}`)
      return filesOf(detail)
    },

    readFile: async (instanceId) => {
      const res = await http.get<{ content: string | null }>(`/api/v1/scenarios/${Number(instanceId)}/script`)
      return res.content ?? ''
    },

    writeFile: async (instanceId, file, content) => {
      if (file.kind !== 'jmx') throw new Error(`压测域暂只支持 jmx 文件：${file.kind}`)
      await http.put(`/api/v1/scenarios/${Number(instanceId)}/script`, { content, note: '工作台保存' })
    },

    actions: (instance) => {
      const id = instance ? Number(instance.id) : null
      const acts: WorkbenchAction[] = [
        {
          key: 'perf.debug', label: '调试脚本', disabled: !id || !deps.canManage,
          run: async () => {
            if (!id) return
            interface DebugDiag { level?: string; message?: string }
            const res = await http.post<{ ok?: boolean; items?: DebugDiag[] }>(
              `/api/v1/scenarios/${id}/debug-script`, {},
            )
            const items = res.items ?? []
            const bad = items.filter((it) => it.level === 'error').length
            message[bad ? 'warning' : 'success'](`脚本校验：${bad ? bad + ' 项问题' : '通过'}（${items.length} 条诊断）`)
          },
        },
      ]
      return acts
    },

    statusLines: (instance) => {
      const lines: WorkbenchStatusLine[] = []
      if (instance) {
        const engine = (instance.meta?.engine as string) ?? ''
        if (engine) lines.push({ label: '引擎', value: engine })
        lines.push({ label: '工作副本', value: '保存即写工作副本（提交版本走脚本编辑页）' })
      }
      return lines
    },
  }
}

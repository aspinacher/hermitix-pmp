import type {
  WorkbenchAction, WorkbenchAdapter, WorkbenchFile, WorkbenchFileGroup,
  WorkbenchInstance, WorkbenchStatusLine,
} from '@hermitix-orbit/plugin-ui'
import { buildSavePayload } from './ideTypes'
import type { MockRuleRow, VFile } from './ideTypes'
import type { PluginPageProps } from '@hermitix-orbit/plugin-ui'
import type { MockInstanceLite } from './mockOps'
import { dispatchInstance, packAndDownload } from './mockOps'

/**
 * 挡板域适配器（S-98b W2）：WorkbenchAdapter 契约的 **mock 实现**。
 *
 * <p>工厂收组件的既有闭包（loadRules/fileText/保存），映射到契约——**逻辑零搬迁**，
 * 契约由 TS 强制。第二域（压测）接入时照此工厂形态实现自己的适配器。</p>
 */

/** mock 实例 → 契约实例投影（httpPort/runtimeCode 进 meta，契约不解释）。 */
function toInstance(row: MockInstanceLite): WorkbenchInstance {
  return { id: row.id, name: row.name, status: row.status, meta: { httpPort: row.httpPort, runtimeCode: row.runtimeCode } }
}

/** 契约实例 → mock 实例（从实例表反查；下拉/深链都会先 loadInstances，反查必中）。 */
function fromInstance(instances: MockInstanceLite[], id: WorkbenchInstance['id']): MockInstanceLite | null {
  return instances.find((row) => row.id === Number(id)) ?? null
}

/** 契约文件 → mock VFile（kind 同名映射；scope 缺省 txn）。 */
function toVFile(file: WorkbenchFile): VFile {
  return {
    key: file.key, txnId: Number(file.groupId), txnName: file.groupLabel,
    kind: file.kind === 'script' ? 'script' : 'meta', label: file.label, scope: 'txn',
  }
}

/** 工厂依赖面：MockScriptIde 既有闭包的窄签名（逻辑不动，只对形状）。 */
export interface MockWorkbenchDeps {
  http: PluginPageProps['http']
  /** 实例行缓存（组件状态；深链/下拉已加载）。 */
  getInstances: () => MockInstanceLite[]
  loadInstances: () => Promise<MockInstanceLite[]>
  /** 规则行 → 组 + 虚拟文件投影（useRuntimeFiles 的产物在此消费）。 */
  listFiles: (instanceId: number) => Promise<{ groups: WorkbenchFileGroup[]; files: WorkbenchFile[] }>
  readFile: (instanceId: number, file: VFile) => Promise<string>
  /** 写回后的刷新（loadRules）。 */
  afterWrite: (instanceId: number) => Promise<void>
}

export function createMockWorkbenchAdapter(deps: MockWorkbenchDeps): WorkbenchAdapter {
  return {
    domain: 'mock',
    listInstances: async () => (await deps.loadInstances()).map(toInstance),

    listFiles: (instanceId) => deps.listFiles(Number(instanceId)),

    readFile: async (instanceId, file) => deps.readFile(Number(instanceId), toVFile(file)),

    writeFile: async (instanceId, file, content) => {
      const rule = (await deps.listFiles(Number(instanceId))).groups
        .map((g) => g.payload as MockRuleRow)
        .find((row) => String(row.id) === String(file.groupId))
      if (!rule) throw new Error(`交易不存在：${file.groupId}`)
      const payload = buildSavePayload(rule, file.kind === 'script' ? 'script' : 'meta', content)
      await deps.http.put(`/api/v1/mock-instances/${Number(instanceId)}/rules/${rule.id}`, payload)
      await deps.afterWrite(Number(instanceId))
    },

    actions: (instance) => {
      const lite = instance ? fromInstance(deps.getInstances(), instance.id) : null
      const runs: WorkbenchAction[] = [
        {
          key: 'mock.pack', label: '打包', disabled: !lite,
          run: async () => { if (lite) await packAndDownload(deps.http, lite) },
        },
        {
          key: 'mock.dispatch', label: '下发', disabled: !lite,
          run: async () => { if (lite) await dispatchInstance(deps.http, lite) },
        },
      ]
      return runs
    },

    statusLines: (instance) => {
      const lite = instance ? fromInstance(deps.getInstances(), instance.id) : null
      const lines: WorkbenchStatusLine[] = []
      if (lite) {
        lines.push({ label: '端口', value: String(lite.httpPort) })
        lines.push({ label: '状态', value: lite.status === 'RUNNING' ? '运行中' : lite.status === 'STOPPED' ? '已停止' : '未知' })
      }
      return lines
    },
  }
}

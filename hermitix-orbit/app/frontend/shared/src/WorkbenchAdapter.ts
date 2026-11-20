import type { ReactNode } from 'react'

/**
 * 工作台域适配器契约（S-98b W2，25 册 §7.3「能力进平台、数据留域」）：
 * 域把自身配置**投影成虚拟文件组**，工作台经本契约读写——所见即所发。
 *
 * <p>外壳（{@link Workbench}）管布局与标签；**数据与动作全部由域经适配器供给**。
 * 第二域（压测）接入时只实现本接口，不再复制 IDE 骨架。</p>
 *
 * <p>方法命名与施工方案 W2 行一致：listInstances / listFiles / readFile / writeFile /
 * actions / statusLines。域语义字段（端口、运行时等）走 meta 载荷，不进契约。</p>
 */

/** 工作台实例上下文：域实例的通用投影（mock=挡板实例；压测=场景实例）。 */
export interface WorkbenchInstance {
  id: string | number
  name: string
  /** 域状态词（mock: RUNNING/STOPPED；压测: DRAFT/PUBLISHED…）。工作台只透传展示。 */
  status?: string
  /** 域自有字段（httpPort、runtimeCode…）——契约不解释，域自己消费。 */
  meta?: Record<string, unknown>
}

/** 虚拟文件：域配置到「文件」的投影（mock: main.groovy/transaction.yaml；压测: scenario.jmx/params.yaml）。 */
export interface WorkbenchFile {
  /** 工作台内唯一键。**跨域隔离靠域前缀**（Monaco model path 用 `domain:key`）。 */
  key: string
  /** 所属组 id（树的一级节点：交易名 / 场景名）。 */
  groupId: string
  groupLabel: string
  /** 域语义的文件种类——决定编辑器语言与保存路径（mock: meta/script；压测: scenario/params）。 */
  kind: string
  /** 树/标签显示名。 */
  label: string
}

/** 文件组：树的一级节点（组 = 交易/场景，叶子 = 虚拟文件）。 */
export interface WorkbenchFileGroup {
  id: string
  label: string
  /** 组的域载荷（mock: MockRuleRow；压测: 场景行）——树右键菜单要用。 */
  payload?: unknown
}

/** 顶栏动作描述（W4 接 ops 编排：打包→下发→试跑；域声明，域自执行）。 */
export interface WorkbenchAction {
  key: string
  label: string
  /** 动作可用性（如「未选中实例时禁用打包」）。 */
  disabled?: boolean
  run: () => void | Promise<void>
}

/** 状态面板行（标签栏下的两三条域状态线）。 */
export interface WorkbenchStatusLine {
  label: string
  value: ReactNode
}

/**
 * 域适配器：工作台数据面的完整契约。
 * React 渲染（树/菜单/编辑器）仍由域实现——契约只收口**数据与动作**，
 * 让外壳一般化的同时不给域套 DOM 模子。
 */
export interface WorkbenchAdapter {
  /** 域标识：Monaco model 路径前缀 + 持久化命名空间（如 `mock` / `perf`）。 */
  domain: string
  /** 实例列表（上下文选择 + 深链解析）。 */
  listInstances(): Promise<WorkbenchInstance[]>
  /** 实例的文件组 + 虚拟文件（树与标签的数据源）。 */
  listFiles(instanceId: WorkbenchInstance['id']): Promise<{ groups: WorkbenchFileGroup[]; files: WorkbenchFile[] }>
  /** 读文件内容（未落草稿时的初值）。 */
  readFile(instanceId: WorkbenchInstance['id'], file: WorkbenchFile): Promise<string>
  /** 写回域（保存：文件内容写回域表，mock=scriptMode/scriptBody 或 meta 解析）。 */
  writeFile(instanceId: WorkbenchInstance['id'], file: WorkbenchFile, content: string): Promise<void>
  /** 顶栏动作组（打包/下发/试跑/返回列表…；域声明域执行）。 */
  actions(instance: WorkbenchInstance | null): WorkbenchAction[]
  /** 状态面板行（实例健康/端口等）。 */
  statusLines(instance: WorkbenchInstance | null): WorkbenchStatusLine[]
}

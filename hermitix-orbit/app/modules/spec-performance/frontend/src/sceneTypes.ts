// 场景编辑器的类型与纯常量（S-210 拆分：从 PerfSceneEditor.tsx 搬出，行为零改动）。
//
// 拆分的理由：compliance「前端单文件 ≤500 行」ratchet 只降不升——
// 动 671 行的组件前先按主题拆，不在一个文件里叠。

/** 测试单元草稿（引擎内并发单元：JMeter 线程组 / k6 executor…）。 */
export interface SceneUnitDraft {
  /** 稳定的行 key（渲染用；不带去后端） */
  key: number
  groupName: string
  /** 引擎分配（单元级，S-133）：空 = 继承脚本 / 场景 */
  engine?: string
  users?: number
  /** ITERATION（按迭代次数）/ DURATION（按持续时间） */
  mode: string
  loops?: number
  durationSec?: number
  rampUpSec?: number
  delaySec?: number
  onError: string
  /** 该线程组跑完后的**等待时长**（界面没有这一列，但编辑时必须原样带回，别把已有值清零） */
  waitSec?: number
}

/** 测试脚本草稿（场景内一行：选哪个脚本 + 串/并行 + 引擎·池·延时）。 */
export interface SceneScriptDraft {
  key: number
  scenarioId: number | null
  /** 引擎分配（脚本级，S-133）：空 = 继承场景 */
  engine?: string
  /** 运行时版本（脚本级，S-133）：JDK / Node 安装目录名；空 = 继承场景 */
  runtime?: string
  /** 资源池（脚本级，S-133）：空 = 继承场景 */
  poolId?: number
  /** 统一延时启动(秒)：本脚本整体晚多少秒开始 */
  delaySec?: number
  parallel: boolean
  groups: SceneUnitDraft[]
  /** 脚本的全部测试单元清单（S-157：场景从脚本「选用」，不手填名字） */
  pool?: ThreadGroup[]
  /** 该脚本跑完后的等待时长（同上：界面不编辑，但编辑时原样带回） */
  waitSec?: number
}

export interface ScenarioOption { id: number; name: string }
export interface ThreadGroup { id: number; name: string; numThreads?: number; rampUpSec?: number; durationSec?: number }
export interface PressureRow {
  groupName: string
  users?: number
  mode: string
  loops?: number
  durationSec?: number
  rampUpSec?: number
  delaySec?: number
  onError: string
  waitSec?: number
}

/** 出错处理候选项（与线程组同口径，界面不手填）。 */
export const ERROR_OPTIONS = [
  { value: 'CONTINUE', label: '继续（忽略错误）' },
  { value: 'START_NEXT_LOOP', label: '启动下一循环' },
  { value: 'STOP_THREAD', label: '停止当前线程' },
  { value: 'STOP_TEST', label: '停止测试' },
]

/** 引擎 / 运行时 / 资源池「留空＝继承下一级」的统一提示（就近覆盖：脚本 > 场景）。 */
export const INHERIT_HINT = '留空 = 继承下一级（脚本 > 场景）'

/** 全局自增 key（行）——只在本组件内用于渲染，不参与提交 */
let keySeed = 1
export const nextKey = () => keySeed++

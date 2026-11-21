import type { PluginPageProps } from '@hermitix-orbit/plugin-ui'

/**
 * 挡板实例的**运维编排**（S-92b）：部署 / 停止 / 下发 / 打包下载。
 *
 * <p>为什么要抽出来：「挡板工具」页与「挡板脚本 IDE」页都要这几个动作，
 * 逻辑（幂等建编排 → 执行 → 轮询 → 回写状态）只该有一处定义（一处定义铁律）。</p>
 *
 * <p>跨插件只走运维中心的**公开接口**（`/ops/actions`、`/ops/pipelines`、`/ops/runs`），
 * 不读它的表——插件解耦。</p>
 */
/** ActionTemplate/Pipeline 资源的 spec 是 JSON 串（S-309 R5 资源模型）——安全解析为对象。 */
export function parseSpec(raw?: string): Record<string, unknown> {
  if (!raw) return {}
  try {
    const v = JSON.parse(raw)
    return typeof v === 'object' && v !== null ? v as Record<string, unknown> : {}
  } catch {
    return {}
  }
}

export interface MockInstanceLite {
  id: number
  name: string
  nodeId?: number
  httpPort: number
  workDir?: string
  deployArtifactId?: number
  /** 部署形态（S-94）：CONTAINER = 目标机 docker run；VM = 目标机进程式（默认 CONTAINER） */
  deployForm?: string
  /** **运行时实现**（S-234 P3）：指 `mock_runtime.code`；空 = 内置默认。 */
  runtimeCode?: string
  /** 部署环境池（S-94；空 = 未挂池、直接指定 nodeId） */
  poolId?: number
  external: number
  status: string
  /** 最后一次**打包**的时间（S-221）：打包是纯计算，产出在平台侧 */
  lastPackTime?: string
  /** 最后一次**下发**的时间（S-221）：下发把交易组投到了目标机 */
  lastDispatchTime?: string
}

type Http = PluginPageProps['http']

/**
 * 内置动作的**稳定键**（S-234 P2）——运维中心按 code 幂等种入
 * （见 {@code OpsActionHandler.seedBuiltinActions}）。
 *
 * <p><b>为什么是 code 而不是中文名</b>：此前这里存的是「挡板部署」这样的**显示名**，
 * 而 ops 后端也按显示名种子——两边**各存一份中文字符串**，靠巧合对上：
 * 后端改名 / 换语言 / 用户改了显示名 ⇒ **挡板部署静默失效**（找不到动作就抛错）。
 * 改用稳定键后，引用与显示名**解耦**。</p>
 */
export const BUILTIN_DEPLOY = 'disguiser.deploy'
export const BUILTIN_STOP = 'disguiser.stop'
export const BUILTIN_DISPATCH = 'disguiser.dispatch'
/** 容器形态（S-94）：docker run 起 disguiser 容器。 */
export const BUILTIN_DEPLOY_CONTAINER = 'disguiser.deploy.container'
export const BUILTIN_STOP_CONTAINER = 'disguiser.stop.container'
export interface RunOutcome {
  status: string
  ok: boolean
  /**
   * 动作的**语义效果**（S-234 P2）：START / STOP / NONE——**由后端声明**（`ops_action.effect`）。
   *
   * <p>用于回写实例状态时判「这次是启动还是停止」：**读后端声明的值**，
   * 不在前端靠字符串猜（此前是 `actionName.includes('停止')`——换语言即错，且是静默错）。</p>
   */
  effect?: string
}

/**
 * 跑一条内置动作：幂等建编排 `mock-{实例}-{动作}` → 执行 → 轮询结果。
 * 返回最终状态（REMOTE 等不到收敛时 status=RUNNING，`ok=false`——去编排页看明细）。
 */
export async function runBuiltin(http: Http, instance: MockInstanceLite, actionCode: string,
                                 extraParams: Record<string, string>): Promise<RunOutcome> {
  const actions = await http.get<{ id: number; name: string; spec?: string }[]>('/api/v1/ops/resources/actiontemplates')
  // **按稳定键找**（S-234 P2），不是按显示名——显示名可能被改、被翻译。
  const action = actions.find((row) => parseSpec(row.spec).code === actionCode)
  if (!action) {
    throw new Error(`找不到内置动作「${actionCode}」——先打开一次「运维中心 › 动作」让内置动作种入`)
  }
  if (!instance.workDir) {
    throw new Error('该实例没填工作目录（workDir）——部署/下发要往那里写文件')
  }
  const steps = [{
    seq: 1,
    actionId: action.id,
    nodeId: instance.nodeId ?? undefined,
    timeoutSec: 120,
    params: { workDir: instance.workDir, port: String(instance.httpPort), ...extraParams },
  }]
  // 编排名也用**稳定键**（此前用中文动作名 ⇒ 换语言后编排名会变，等于每种语言建一批编排）
  const pipelineName = `mock-${instance.id}-${actionCode}`
  const pipelines = await http.get<{ id: number; name: string }[]>('/api/v1/ops/resources/pipelines')
  let pipelineId = pipelines.find((row) => row.name === pipelineName)?.id
  if (pipelineId) {
    // 资源 API 更新按**名**寻址（PATCH 覆盖 spec；steps 进 spec.steps）
    await http.patch(`/api/v1/ops/resources/pipelines/${encodeURIComponent(pipelineName)}`, { spec: { steps } })
  } else {
    const created = await http.post<{ id: number }>('/api/v1/ops/resources/pipelines',
      { name: pipelineName, spec: { steps } })
    pipelineId = created.id
  }
  const run = await http.post<{ runId: number; status: string }>(`/api/v1/ops/pipelines/${pipelineId}/run`)
  if (!run.runId) {
    // 已下发、等执行机领取（agent PULL 通道）
    return { status: 'PENDING', ok: false }
  }
  const final = await pollRun(http, run.runId)
  return {
    status: final?.status ?? 'RUNNING',
    ok: final?.status === 'SUCCESS',
    // **带上后端声明的 effect**（S-234 P2）：调用方据此回写状态，不必自己猜。
    effect: String(parseSpec(action.spec).effect ?? ''),
  }
}

/** 轮询运行结果（LOCAL 同步跑完即终态；REMOTE 等 agent，超时返回 null）。 */
export async function pollRun(http: Http, runId: number, tries = 24) {
  for (let i = 0; i < tries; i++) {
    const run = await http.get<{ status: string }>(`/api/v1/ops/runs/${runId}`)
    if (run.status === 'SUCCESS' || run.status === 'FAILED' || run.status === 'PARTIAL') {
      return run
    }
    await new Promise((resolve) => setTimeout(resolve, 2500))
  }
  return null
}

/**
 * 按动作结果回写实例状态（只认 RUNNING/STOPPED/UNKNOWN——后端也会校验）。
 *
 * <p><b>「是不是停止动作」读动作的 `effect` 字段**（S-234 P2），
 * 不再靠 `actionName.includes('停止')` **猜中文字符串**——
 * 那种判据在换语言 / 改显示名后就会错，而且是**静默错**（状态回写成 RUNNING）。</p>
 */
export async function writeStatus(http: Http, instance: MockInstanceLite, outcome: RunOutcome,
                                  actionCode: string) {
  // **判据：后端声明的 effect**（START / STOP / NONE）——不是前端猜的字符串。
  // 拿不到 effect 时（老数据 / 接口没带）**回落按 code 判**（`disguiser.stop` 家族）。
  const effect = outcome.effect
  const stopped = effect ? effect === 'STOP' : actionCode.includes('.stop')
  const status = outcome.ok ? (stopped ? 'STOPPED' : 'RUNNING') : 'UNKNOWN'
  await http.post(`/api/v1/mock-instances/${instance.id}/status`, { status })
}

export interface PackResult { fileName: string; content: string; txnCount: number }

/** 打包交易组（disguiser 认识的 zip：根层各交易目录）。 */
export async function packTxns(http: Http, instanceId: number): Promise<PackResult> {
  return http.get<PackResult>(`/api/v1/mock-instances/${instanceId}/package`)
}

/** 打包并触发浏览器下载。 */
export async function packAndDownload(http: Http, instance: MockInstanceLite): Promise<PackResult> {
  const pack = await packTxns(http, instance.id)
  const bytes = Uint8Array.from(atob(pack.content), (ch) => ch.charCodeAt(0))
  const url = URL.createObjectURL(new Blob([bytes], { type: 'application/zip' }))
  const link = document.createElement('a')
  link.href = url
  link.download = pack.fileName || 'group.zip'
  link.click()
  URL.revokeObjectURL(url)
  return pack
}

/**
 * 部署：把实例绑定的 disguiser 制品拉到目标机并拉起。
 * **按部署形态选动作**（S-94）：CONTAINER 走「挡板部署(容器)」（docker run）；否则走进程式「挡板部署」。
 * 只传制品**令牌**（不拼下载 URL）——目标机用 **agent 自己的 `PLATFORM_URL`** 拉包（S-96：管理员
 * 浏览器的 origin 目标机够不着，如容器里 `localhost` 指的是它自己）。
 */
export async function deployInstance(http: Http, instance: MockInstanceLite,
                                       image?: string): Promise<RunOutcome> {
  if (!instance.deployArtifactId) {
    throw new Error('该实例没选运行时制品（编辑实例 → 「运行时制品」，从制品库里选一个）')
  }
  const detail = await http.get<{ downloadToken?: string; filename?: string }>(
    `/api/v1/artifacts/${instance.deployArtifactId}`)
  if (!detail.downloadToken) {
    throw new Error('该制品没有下载令牌（老数据）——重新上传一次制品即可')
  }
  const token = detail.downloadToken
  // **{jar}**：运行时包的文件名（S-218）——命令模板里不再写死 `disguiser.jar`，
  // 拉下来叫什么、起的就叫什么，「换一种挡板实现」才真的能做到。
  // **取不到文件名就不猜**（S-234 P3）：宁可报错也不拿一个错的包名去跑（错的包名 = 静默起不来）。
  const jar = detail.filename
  if (!jar) {
    throw new Error('该制品没有文件名（老数据）——重新上传一次制品即可')
  }
  if (instance.deployForm === 'CONTAINER') {
    // **容器镜像取自运行时清单**（S-234 P3）——换实现换镜像是**改数据**不是改代码。
    // **镜像由调用方给**（从运行时清单取）——本模块**不 import 运行时模块**，
    // 那会让它被内联进本 chunk、两处引用各拿一份实例（实测报 e.find is not a function）。
    // 镜像取不到就**不给这个参数**（动作模板自己声明了 defaultValue ⇒ 后端会兜底）
    return runBuiltin(http, instance, BUILTIN_DEPLOY_CONTAINER,
      image ? { token, jar, image } : { token, jar })
  }
  return runBuiltin(http, instance, BUILTIN_DEPLOY, { token, jar })
}

/** 停止：按部署形态选动作（容器形态 docker rm -f；进程形态按端口 kill）。 */
export async function stopInstance(http: Http, instance: MockInstanceLite): Promise<RunOutcome> {
  const action = instance.deployForm === 'CONTAINER' ? BUILTIN_STOP_CONTAINER : BUILTIN_STOP
  // 停止也要按**同一个文件名**找进程——运行时换了名字，`grep disguiser.jar` 就找不到了。
  // **取不到文件名就不猜**（S-234 P3）：错的包名 = 停错进程 / 停不到进程。
  const jar = instance.deployArtifactId
    ? (await http.get<{ filename?: string }>(`/api/v1/artifacts/${instance.deployArtifactId}`)
        .catch(() => ({} as { filename?: string }))).filename
    : undefined
  if (!jar) {
    throw new Error('取不到运行时包的文件名——重新上传一次制品，或检查该挡板是否选了运行时制品')
  }
  return runBuiltin(http, instance, action, { jar })
}

/**
 * 下发：打包本实例规则，base64 内联进「挡板下发」动作参数，落盘到实例 scripts/httpServer/。
 *
 * <p>**成功后回写「最后下发时间」**（S-221）：此前**完全没有**这个信息——
 * 用户下发完不知道目标机上跑的是哪版规则，只能反复重发。
 * 回写失败**不阻断下发**（下发本身已经做完了，记录只是附加信息）。</p>
 */
export async function dispatchInstance(http: Http, instance: MockInstanceLite): Promise<RunOutcome> {
  const pack = await packTxns(http, instance.id)
  if (!pack.txnCount) {
    throw new Error('该实例下没有启用的规则，没什么可下发')
  }
  const outcome = await runBuiltin(http, instance, BUILTIN_DISPATCH, { zipBase64: pack.content })
  if (outcome.ok) {
    await http.post(`/api/v1/mock-instances/${instance.id}/dispatched`, {}).catch(() => undefined)
  }
  return outcome
}

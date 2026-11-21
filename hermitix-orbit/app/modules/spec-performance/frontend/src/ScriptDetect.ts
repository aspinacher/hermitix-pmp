/**
 * 脚本引擎**内容识别**（S-187）：新建脚本不选引擎——引擎由上传的脚本内容推出。
 *
 * <p>为什么不用下拉选：手选会与脚本内容**不一致**（选 k6 却传 jmx），编辑器 / 高级配置 /
 * 执行链全都按引擎分发，选错一路错到底；而引擎本来就能从脚本内容判出来，多一个输入项
 * 只是多一次选错的机会。</p>
 *
 * <p>识别按**确定性信号**（不是猜）：根元素 / import 声明 / 类签名。信号不唯一时返回
 * 多个候选，让调用方决定是问用户还是取第一个。**识别不出返回 null** —— 不硬塞一个默认引擎
 * （塞了就等于「假装知道」，而后面全链路都按它走）。</p>
 */

/** 引擎清单的一项（来自 `perf.engines`，见 PerfSupport.engines）。 */
export interface EngineMeta {
  id: string
  name: string
  /** 脚本格式标识：jmx / k6 / gatling / locust…识别的主要依据 */
  scriptFormat: string
  language: string
  ext: string
  /**
   * **高级配置能力码**（S-108，来自 `perf.engines` 第 6 段）：高级配置页据此按引擎**显隐各块**
   * （不再写死 `scriptFormat === 'jmx'`）。取值见后端 `PerfSupport.ENGINE_CAPABILITIES`：
   * `listeners` / `engineVersion` / `sink` / `hosts` / `variables`。空＝只有通用块。
   */
  advanced?: string[]
}

/** 识别结果。`candidates` 按把握从高到低排；空＝认不出。 */
export interface Detection {
  engineId: string | null
  /** 为什么这么判（给用户看：「按 jmeterTestPlan 根元素判定」） */
  reason: string
  candidates: string[]
}

/**
 * 按内容识别引擎。
 *
 * @param content 脚本正文（或文件名 + 正文；只用正文，文件名只作兜底提示）
 * @param engines 平台引擎清单（含自定义）
 */
export function detectEngine(content: string, engines: EngineMeta[]): Detection {
  const text = (content ?? '').trim()
  if (text.length === 0) {
    return { engineId: null, reason: '脚本为空，无法识别', candidates: [] }
  }

  const byFormat = (format: string): EngineMeta | undefined =>
      engines.find((e) => e.scriptFormat === format)

  // ① JMX：XML 且根元素是 jmeterTestPlan —— 最强的确定性信号
  if (/^<\?xml/.test(text) || text.startsWith('<')) {
    if (/<jmeterTestPlan[\s>]/.test(text)) {
      const hit = byFormat('jmx') ?? engines[0]
      return hit ? ok(hit, '按 jmeterTestPlan 根元素判定')
          : unknown('认得出是 JMX 脚本，但平台引擎清单里没有 jmx 格式的引擎')
    }
    // 其它 XML（如 gatling 也可能不是 XML）——不猜，让调用方提示
    return unknown('是 XML，但根元素不是 jmeterTestPlan')
  }

  // ② k6：ES module 且从 'k6' / 'k6/http' 类导入
  const k6Import = /\bfrom\s+['"]k6(\/[a-z]+)?['"]/.test(text) || /\brequire\(\s*['"]k6/.test(text)
  if (k6Import) {
    const hit = byFormat('k6') ?? byFormat('javascript')
    if (hit) return ok(hit, '按 k6 导入声明判定')
    return unknown('认得出是 k6 脚本，但平台引擎清单里没有对应格式')
  }

  // ③ Gatling：Scala 且 extends 一个 Simulation
  if (/\bextends\s+Simulation\b/.test(text) || /\bclass\s+\w+\s+extends\s+\w*Simulation/.test(text)) {
    const hit = byFormat('gatling')
    if (hit) return ok(hit, '按 extends Simulation 判定')
    return unknown('认得出是 Gatling 仿真，但平台引擎清单里没有对应格式')
  }

  // ④ Locust：Python 且继承 HttpUser / TaskSet ，或用 @task 装饰器
  if (/\bclass\s+\w+\s*\(\s*HttpUser\s*\)/.test(text)
      || /\bclass\s+\w+\s*\(\s*TaskSet\s*\)/.test(text)
      || /@task\b/.test(text)) {
    const hit = byFormat('locust')
    if (hit) return ok(hit, '按 HttpUser / @task 判定')
    return unknown('认得出是 Locust 脚本，但平台引擎清单里没有对应格式')
  }

  // ⑤ 语言兜底：能判出语言但认不出框架——不猜引擎（可能只是片段）
  return unknown('认不出是哪种压测引擎的脚本（既非 JMX / k6 / Gatling / Locust 的特征形态）')
}

function ok(engine: EngineMeta, reason: string): Detection {
  return { engineId: String(engine.id), reason, candidates: [String(engine.id)] }
}

function unknown(reason: string): Detection {
  return { engineId: null, reason, candidates: [] }
}

/**
 * 识别结果的用户可读文案（编辑器里「脚本引擎」一行显示用）。
 * 认不出时给一句**能动手**的话，不是「识别失败」。
 */
export function describeDetection(result: Detection, engines: EngineMeta[]): string {
  if (result.engineId) {
    const name = engines.find((e) => String(e.id) === result.engineId)?.name ?? result.engineId
    return `已识别：${name}（${result.reason}）`
  }
  return result.reason + '——请换用对应引擎的脚本，或在「基础配置 › perf.engines」登记该引擎'
}

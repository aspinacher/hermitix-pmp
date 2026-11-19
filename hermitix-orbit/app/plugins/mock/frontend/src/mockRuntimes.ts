import { useCallback, useEffect, useMemo, useState } from 'react'
import type { PluginPageProps } from '@hermitix-orbit/plugin-ui'
import { listRows } from './listRows'

/**
 * **挡板运行时**（S-234 P3）——「一种挡板实现」的声明。
 *
 * <p><b>为什么单独一个文件</b>：此前这个类型与取数函数放在 {@code mockOps.ts} 里，
 * 而 {@code mockOps.ts} 被 {@code MockInstanceForm} 与 {@code MockScriptIde} 同时引用
 * ⇒ 打包后**两处各拿一份模块实例**，其中一处因模块初始化顺序拿到的是**未初始化的绑定**
 * （运行时报 {@code e.find is not a function}）。</p>
 *
 * <p><b>为什么导出成一个对象、不是一个模块的多个函数</b>：这个模块会被内联进共享 chunk
 * （{@code mockOps} 那个 chunk 被 {@code MockScriptIde} 与 {@code MockInstanceForm} 共用），
 * 而**跨 chunk 的具名导出在压缩后名���会一一对应**——实测出现过
 * 「两个不同的导出被映射成同一个名字」⇒ 调用方拿到的是**另一个函数**
 * （报 {@code e.find is not a function} 这类看不懂的错）。
 * ⇒ <b>只导出一个对象</b>：一个导出 ⇒ 不存在映射错位；调用方写
 * {@code mockRuntimes.find(...)}，读起来也直白。</p>
 */

/** **运行时实现**的一行——「一种挡板实现」的声明。 */
export interface MockRuntime {
  /** 稳定键：外部引用用它，不随显示名变。 */
  code: string
  name: string
  /** 部署形态（怎么装）：CONTAINER / VM。 */
  deployForm?: string
  /** 运行时包的形态：jar / archive / image。 */
  packageKind?: string
  /** 制品库分类（运行时包归哪一类）。 */
  artifactCategory?: string
  /** 脚本语言（groovy / lua …）。 */
  scriptLanguage?: string
  /** **IDE 虚拟文件集**：[{name, kind, language}]，kind = meta / script。 */
  files?: { name: string; kind: string; language: string }[]
  /** **实现专属的参数默认值**（--mode / scriptDir / logFile / containerName / containerPort / image）。 */
  paramDefaults?: Record<string, string | number>
  /** 默认端口（实例表单的缺省）。 */
  portDefault?: number
  /** 容器基础镜像（容器形态用）。 */
  containerImage?: string
  /** 容器内端口。 */
  containerPort?: number
  /** 1 = 内置实现（可改不可删）。 */
  builtin?: number
  description?: string
}

type Http = PluginPageProps['http']

/** 容器镜像的兜底值（须含 JRE；目标机上需可拉取/已缓存）。 */
const DEFAULT_CONTAINER_IMAGE = 'hermitix-orbit-agent'

/**
 * 取运行时清单（**一次**，取不到回空数组）。
 *
 * <p>前端用它替代此前写死的实现常量（{@code disguiser.jar} / {@code hermitix-orbit-agent} / {@code 11000}）。
 * 取不到时用兜底常量——**不让「取不到清单」变成「部署不了」**。</p>
 */
async function load(http: Http): Promise<MockRuntime[]> {
  const data = await http.get<unknown>('/api/v1/mock-runtimes').catch(() => [])
  return listRows<MockRuntime>(data)
}

/** 按 code 取一个运行时（取不到回 undefined）。 */
function find(runtimes: MockRuntime[], code?: string): MockRuntime | undefined {
  return runtimes.find((row) => row.code === (code || 'disguiser'))
}

/**
 * 取某实现的**容器镜像**。
 *
 * <p>真源＝`mock_runtime` 表的 `container_image`；取不到 ⇒ 用兜底常量
 * （不让「清单取不到」变成「部署不了」）。</p>
 */
async function containerImage(http: Http, runtimeCode?: string): Promise<string> {
  const runtime = find(await load(http), runtimeCode)
  return runtime?.containerImage || DEFAULT_CONTAINER_IMAGE
}

/**
 * **运行时相关的全部能力**（单个导出 ⇒ 跨 chunk 不会映射错位，见本文件头的说明）。
 */
export const mockRuntimes = { load, find, containerImage, parseFiles }

/**
 * 解析运行时的 **IDE 虚拟文件集**。
 *
 * <p><b>为什么必须解析</b>：库里存的是 **JSON 文本**（长文本列），接口**原样回字符串**
 * ⇒ 直接 `files.find(...)` 会报「e.find is not a function」——
 * 症状（一个看不懂的错）与原因（形状不对）隔着好几层。</p>
 *
 * @param raw 接口回的文件集（字符串或已是数组）
 */
function parseFiles(raw: unknown): { name: string; kind: string; language: string }[] {
  if (Array.isArray(raw)) {
    return raw as { name: string; kind: string; language: string }[]
  }
  if (typeof raw === 'string' && raw.trim()) {
    try {
      const parsed = JSON.parse(raw)
      return Array.isArray(parsed) ? parsed : []
    } catch {
      return []
    }
  }
  return []
}

/**
 * **当前挡板用的运行时文件集**（S-234 P3）——IDE 的虚拟文件名与语法高亮由它给。
 *
 * <p>**为什么做成 hook**：`MockScriptIde.tsx` 已经 1200+ 行（S-210 的 500 行门禁是**结构债**，
 * 本项不背锅但也不让它更糟）——把「加载清单 + 派生文件集」这两件事搬到这里，
 * IDE 那边只剩一次调用。</p>
 *
 * @param http 平台 HTTP 客户端
 * @param runtimeCode 该挡板用的运行时（空 = 内置默认）
 */
export function useRuntimeFiles(http: Http, runtimeCode?: string) {
  const [runtimes, setRuntimes] = useState<MockRuntime[]>([])

  // 运行时清单（一次）——IDE 的虚拟文件名由它给。
  const loadRuntimeList = useCallback(async () => {
    const rows = await load(http)
    setRuntimes(rows)
    return rows
  }, [http])

  useEffect(() => { void loadRuntimeList() }, [loadRuntimeList])

  const files = useMemo(() => {
    const runtime = find(runtimes, runtimeCode)
    // ⚠️ **files 在库里是 JSON 文本，接口原样回字符串** ⇒ 直接 `files.find(...)` 会报
    // 「e.find is not a function」（症状与原因隔着好几层，最难查的一类）。先解析。
    return parseFiles(runtime?.files)
  }, [runtimes, runtimeCode])

  return useMemo(() => {
    const nameOf = (kind: string, fallback: string) =>
      files.find((file) => file.kind === kind)?.name ?? fallback
    return {
      meta: nameOf('meta', 'transaction.yaml'),
      script: nameOf('script', 'main.groovy'),
      scriptLanguage: files.find((file) => file.kind === 'script')?.language ?? 'java',
      metaLanguage: files.find((file) => file.kind === 'meta')?.language ?? 'yaml',
    }
  }, [files])
}

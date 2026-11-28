/**
 * 插件前端的共享契约。
 *
 * <p>这是宿主（Shell）与插件页面之间**唯一的约定**：宿主把 {@link PluginPageProps} 里的能力
 * 作为 props 注入插件页面，插件页面只依赖这里定义的类型与组件，不依赖宿主的任何内部实现。</p>
 *
 * <p>只此一份、不各拷一份，是为了**杜绝约定漂移**——改这里即全局生效，各插件的类型检查会立刻暴露不兼容。</p>
 *
 * <p>本包 = **类型**（{@link PluginPageProps} / {@link PluginPages} / {@link Envelope}）+
 * **少量共享 UI 组件**（{@link DataTable}）。让契约包携带运行时代码是有意为之：
 * 21 个列表页各写一套排序 / 列宽 / 列设置不现实，由这里提供一份实现，宿主与插件共用。
 * 宿主与插件页面由**同一个 Vite 工程**构建（见 `docs/02_架构设计/前端插件化.md`），
 * 对该包统一走 tsconfig `paths` / Vite `resolve.alias` 解析。</p>
 */
import { createElement, lazy, Suspense, type ComponentType, type ReactNode } from 'react'
// **type-only 导入**：编译期擦除，不会把 monaco / bytemd 拖进依赖图（值导入才会）
import type { CodeEditorProps } from './CodeEditor'
import type { MarkdownEditorProps, MarkdownViewProps } from './Markdown'

/** 插件页面契约：宿主把这些能力作为 props 传给插件页面 */
export interface PluginPageProps {
  /** 统一的后端访问器：自动带 Authorization、解包 Result 信封、统一抛出业务错误 */
  http: {
    get<T>(url: string, params?: Record<string, unknown>): Promise<T>
    post<T>(url: string, body?: unknown): Promise<T>
    put<T>(url: string, body?: unknown): Promise<T>
    /** PATCH：部分更新（如看板卡片拖拽落位 `PATCH /todos/{id}/move`） */
    patch<T>(url: string, body?: unknown): Promise<T>
    del<T>(url: string): Promise<T>
    /** 上传文件（multipart）：`fields` 是随文件一起提交的普通字段 */
    upload<T>(url: string, file: File, fields?: Record<string, string>): Promise<T>
    /**
     * 下载**原始字节**（不进 JSON 信封）。
     *
     * <p>后端有些接口回的是 `RawBytes`（原始二进制，如制品下载）——
     * `get` 会去 `response.json()`，二进制当场解析失败。</p>
     */
    downloadRaw(url: string): Promise<Blob>
    /**
     * **SSE 流**：以 GET 建立 `text/event-stream` 长连接，逐事件回调。
     *
     * <p>`EventSource` 不能带请求头，故这里用 `fetch` + 流式读取实现，从而复用同一套 `Authorization`。
     * 返回一个**关闭函数**（组件卸载时调用即可，会中止连接）。</p>
     */
    stream(url: string, handlers: {
      onEvent(event: string, data: unknown): void
      /** 连接断开 / 出错（主动关闭不会触发） */
      onError?(): void
    }): () => void
  }
  /** 当前用户是否拥有某权限点（按钮级显隐用） */
  hasPermission(code: string): boolean
  /** 路由跳转 */
  navigate(to: string): void
  /** 当前路由参数（如 `/projects/:slug/board` 的 `slug`） */
  params: Record<string, string | undefined>
  /**
   * 当前用户（缺省保证兼容——旧页面不取它也能用）。
   * 列表的列设置等按用户隔离的能力用它拼存储键（见 DataTable）。
   */
  user?: { userId: number; username: string }
  /**
   * 当前**工作类型**（functional / performance / …）；未选工作空间时为 undefined。
   * 业务数据本就按「项目 × 工作类型」隔离，页面需要按类型取平台级字典（如缺陷类型）时用它。
   */
  workType?: string
  /**
   * 是否**平台管理员**（缺省保证兼容）。页面里的「分类选项」等要写平台配置（`sys_config`）的能力据此显隐——
   * 内核的 `PUT /api/v1/system/config` 限管理员。
   */
  isAdmin?: boolean
}

/** 单个插件页面：一个接收 {@link PluginPageProps} 的 React 组件 */
export type PluginPageComponent = ComponentType<PluginPageProps>

/**
 * 插件页面注册表：**路由 key → 页面组件**。
 *
 * <p>每个插件前端在自己的 `src/pages.ts` 里默认导出这样一份表；宿主编译期用 `import.meta.glob`
 * 把各插件的表汇总成一张总表，运行期按后端清单里的路由 key 取组件。这就是「组件注册」——
 * 替掉了原来的 Module Federation 远程加载。</p>
 *
 * <p>组件用 `lazy(() => import('./Xxx'))` 声明，使每个页面仍是独立 chunk、按路由加载。</p>
 */
export type PluginPages = Record<string, PluginPageComponent>

/** 后端统一响应信封 */
export interface Envelope<T> {
  code: number
  message: string
  data: T
  traceId?: string
}

/** 后端分页响应的 `data` 形状（列表类接口通用；`pages` 可缺省、由前端按 total 推算） */
export interface PageData<T> {
  list: T[]
  total: number
  pages?: number
}

// ─── 共享 UI 组件（值导出；页面用 `import { DataTable } from '@hermitix-orbit/plugin-ui'`）───
export { DataTable } from './DataTable'
export type { DataTableProps, DataTableColumn, DataTableSearch } from './DataTable'
export { fetchAll, SERVER_PAGE_MAX } from './page'
export { tableStorageKey } from './table-storage'
export { GrafanaBoardCard, GrafanaPanel, soloUrl, useGrafanaConfig } from './grafana'
export type { GrafanaConfig } from './grafana'
export { ConceptHint, PageTitle, conceptText, CONCEPTS } from './ConceptHint'
// ─── 提示文本覆盖层（S-129，22 册）：resolveText 纯函数 + 模块级覆盖 store ───
export {
  resolveText, applyTextBundle, setTextLocale, setTextOverride, removeTextOverride,
  resetTextOverrides, useTextOverrideState, currentTextLocale, currentTextOverrides,
  BUILTIN_BASE_LOCALE, ALL_LOCALES,
} from './TextOverride'
export type { TextOverrideBundle, TextOverrideState, TextBuiltins } from './TextOverride'

// ─── 重型共享组件：**一律经 lazyBoundary 出 barrel，绝不静态 re-export**（S-167）───
//
// 为什么：本包被 98 个文件 import（绝大多数只想要 DataTable / PageTitle）。
// 静态 re-export 会把被导出组件的**整条依赖链**塞进**每一个**使用者的依赖图——
// 实测首屏因此多背 4.4MB（Monaco 2.61MB + Markdown/bytemd 链 0.6MB + …），
// 而真正用它们的页面只有个位数。lazyBoundary 把「懒加载 + Suspense」收在一处，
// **调用点写法不变**（仍是裸 `<CodeEditor value={...} />`），按需才拉。

/**
 * 把重组件包成「懒加载 + 内建 Suspense 边界」，并**保留 props 类型**。
 *
 * <p>{@code load} 用 `import('./X').then(m => ({ default: m.X }))` 取具名导出——
 * `lazy` 只认 default，具名导出要这样转一手。</p>
 */
function lazyBoundary<P extends object>(
  load: () => Promise<{ default: ComponentType<P> }>,
  fallback?: ReactNode,
): ComponentType<P> {
  const Lazy = lazy(load)
  return function LazyBoundary(props: P) {
    return createElement(Suspense, { fallback: fallback ?? null }, createElement(Lazy, props))
  }
}

/** 编辑器加载中的占位（高度对齐默认值，避免懒加载时页面跳动）。 */
function EditorFallback() {
  return createElement('div', {
    style: {
      height: 240, display: 'flex', alignItems: 'center', justifyContent: 'center',
      border: '1px solid #d9d9d9', borderRadius: 6, color: '#999', fontSize: 12,
    },
  }, '编辑器加载中…')
}

/** Monaco 代码编辑器（S-93c）——用它的只有挡板 IDE / 脚本编辑器 / MockServices 三处。 */
export const CodeEditor = lazyBoundary<CodeEditorProps>(
  () => import('./CodeEditor'), createElement(EditorFallback))

/** Markdown 编辑器（bytemd）。 */
export const MarkdownEditor = lazyBoundary<MarkdownEditorProps>(
  () => import('./Markdown').then((m) => ({ default: m.MarkdownEditor })),
  createElement(EditorFallback))

/** Markdown 只读渲染（列表 / 详情里的描述展示）。 */
export const MarkdownView = lazyBoundary<MarkdownViewProps>(
  () => import('./Markdown').then((m) => ({ default: m.MarkdownView })))
export type { CodeEditorProps }
export type { MarkdownEditorProps, MarkdownViewProps }
export { setMarkdownEngine, getMarkdownEngine, useMarkdownEngine, DEFAULT_ENGINE, MARKDOWN_ENGINES } from './markdown/engineStore'
export type { MarkdownEngine } from './markdown/engineStore'
export { setMarkdownUploader, uploadMarkdownFile, hasMarkdownUploader } from './markdown/upload'
export type { MarkdownUploader } from './markdown/upload'
export { DashboardReports, ReportWidget, StatTiles, BarChart, LineChart, RowsTable, SERIES_COLORS } from './charts'
export type { DashboardWidget, WidgetRow } from './charts'
export { parseOptions, serializeOptions, useOptions, OptionDictEditor } from './optionDict'
export type { Option, DictHttp } from './optionDict'
export {
  showError, ErrorContent, traceIdOf, errorMessageOf,
  resolveErrorDisplayMode, setErrorDisplayMode, DEFAULT_ERROR_DISPLAY,
} from './error'
export type { ErrorDisplayMode } from './error'
export { default as ConvertToDefectDrawer } from './ConvertToDefectDrawer'
export type { ConvertToDefectDrawerProps, DefectSourceType } from './ConvertToDefectDrawer'

// ─── 页面组装（S-232 P4/P5）：配置决定结构，代码决定内容 ───
//
// 「通用布局抽象成组成页面的基础元素」的两个半边：
// - **通用块**（./blocks）：可复用的界面单元（实体列表 / 表单 / 详情…）；
// - **实体注册表**（./entities）：「实体名 → 取数路径 + 默认列」——配置只引用实体名。
export { default as EntityListBlock } from './blocks/EntityListBlock'
export type { EntityListSpec, ColumnSpec, EntityDef } from './blocks/EntityListBlock'
export { ENTITIES, entityDef } from './entities'
export { default as PageRenderer, pageTitle, blockCount, referencedBlocks, layoutLabel } from './page/PageRenderer'
export type { PageSpec, PageLayout, BlockSlot } from './page/PageRenderer'
// **运行时配置**（S-232 P1 分离部署）：插件页据此拼后端地址（webhook 这类后端语义的 URL 不能拼前端 origin）。
export { runtimeConfig, apiUrl, type RuntimeConfig } from '../../src/api/runtimeConfig'

export * from './Workbench'
export * from './WorkbenchAdapter'

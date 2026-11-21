/**
 * **场景编辑页的基础小工具**（从 `PerfScenarioEditor.tsx` 拆出，S-236）。
 *
 * <p><b>为什么拆</b>：{@code PerfScenarioEditor.tsx} 已 2800 行
 * （S-210 的 500 行门禁是**结构债**）——本项新增功能会撞「只降不升」的线，
 * 故先把这几个**纯函数**（无组件依赖）挪出来，让页面文件降下来。
 * 纯搬迁，逻辑一行未改。</p>
 */
/** 状态 → antd Tag 颜色 */
export function statusColor(status: string): string {
  return status === 'RUNNING' ? 'processing' : status === 'DONE' || status === 'SUCCESS' ? 'success'
    : status === 'FAILED' ? 'error' : status === 'STOPPED' ? 'warning' : 'default'
}

/** 进度快照（JSON：activeThreads / tps / errorCount）→ 一行文字 */
export function snapshotText(snapshot?: string): string {
  try {
    const parsed = snapshot ? (JSON.parse(snapshot) as Record<string, unknown>) : undefined
    if (!parsed) {
      return ''
    }
    const errors = Number(parsed.errorCount ?? 0)
    return `线程 ${Number(parsed.activeThreads ?? 0)} · TPS ${Number(parsed.tps ?? 0)}${errors > 0 ? ` · 错误 ${errors}` : ''}`
  } catch {
    return ''
  }
}

/** 资源文件扩展名 → 编辑器语言（不认识就纯文本） */
export function editorLanguageOf(filename?: string): string {
  const ext = (filename ?? '').toLowerCase().split('.').pop() ?? ''
  if (ext === 'json') return 'json'
  if (ext === 'xml') return 'xml'
  if (ext === 'yaml' || ext === 'yml') return 'yaml'
  if (ext === 'properties') return 'ini'
  return 'plaintext'
}

/** 文本文件（可**在线编辑**，S-117）：扩展包与 .zip 是二进制，不给编辑入口。 */
export function isEditableText(file: { kind?: string; filename?: string }): boolean {
  const name = (file.filename ?? '').toLowerCase()
  return file.kind !== 'JAR' && !name.endsWith('.zip') && !name.endsWith('.jar')
}


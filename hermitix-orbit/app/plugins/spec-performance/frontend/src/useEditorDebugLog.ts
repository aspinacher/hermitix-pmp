import { useEffect, useRef, useState } from 'react'
import { showError } from '@hermitix-orbit/plugin-ui'
import type { PluginPageProps } from '@hermitix-orbit/plugin-ui'
import { DEBUG_DONE } from './scenarioModel'
import type { DebugError, DebugRun, DebugSampler } from './scenarioModel'

// **编辑器的运行日志窗口与调试域**（S-217Ⓑ 前置拆分，S-210 口径：只搬家不改行为）：
// 日志缓冲 / 级别过滤 / 窗口高度拖拽 + 调试执行的登记轮询与报告——
// 由 useScriptEditor **无条件调用**，状态生命周期与钩子序不变。

export function useEditorDebugLog({ http, base }: {
  http: PluginPageProps['http']
  base: string
}) {
  /** 脚本编辑器**运行日志窗口**（对应 JMeter 底部的日志面板）：可展开 / 收起；记校验、运行、报错。 */
  const [editorLog, setEditorLog] = useState<{ level: 'INFO' | 'WARN' | 'ERROR'; text: string; time: string }[]>([])
  const [logOpen, setLogOpen] = useState(true)
  /** 日志窗口的**级别**（JMeter 工具栏的「日志级别」）：低于它的日志不显示。 */
  const [logLevel, setLogLevel] = useState<'ERROR' | 'WARN' | 'INFO'>('INFO')
  /** 脚本编辑器的「调试」：正在跟的那条执行 + 实时状态 + 完成后的报告（结果就显示在编辑器里） */
  const [debugRun, setDebugRun] = useState<DebugRun | null>(null)
  const [debugReport, setDebugReport] = useState<{ samplers: DebugSampler[]; errors: DebugError[] } | null>(null)
  /** 「运行日志」窗口的可调高度（拖上边缘改；按住往上拖变高）；本机记住 */
  const [logHeight, setLogHeight] = useState(() => {
    const stored = Number(localStorage.getItem('hermitix-orbit.perf.editor.logHeight'))
    return stored >= 80 && stored <= 1200 ? stored : 180
  })
  const logResizeRef = useRef<{ y: number; height: number } | null>(null)
  const [logResizing, setLogResizing] = useState(false)
  useEffect(() => {
    localStorage.setItem('hermitix-orbit.perf.editor.logHeight', String(logHeight))
  }, [logHeight])
  // 拖动日志窗口上边缘：往上拖变高（上限 80% 视口），往下拖变矮（下限 80px）
  useEffect(() => {
    if (!logResizing) {
      return
    }
    const onMove = (event: MouseEvent) => {
      const start = logResizeRef.current
      if (!start) {
        return
      }
      const next = start.height - (event.clientY - start.y)
      setLogHeight(Math.max(80, Math.min(Math.round(window.innerHeight * 0.8), next)))
    }
    const onUp = () => {
      setLogResizing(false)
      logResizeRef.current = null
    }
    window.addEventListener('mousemove', onMove)
    window.addEventListener('mouseup', onUp)
    return () => {
      window.removeEventListener('mousemove', onMove)
      window.removeEventListener('mouseup', onUp)
    }
  }, [logResizing])
  /** 追加一条编辑器日志（校验 / 运行 / 报错都往这儿写；底部日志窗口展示）。 */
  function pushLog(level: 'INFO' | 'WARN' | 'ERROR', text: string) {
    setEditorLog((prev) => [...prev.slice(-199), { level, text, time: new Date().toLocaleTimeString() }])
  }

  /** 日志级别排序（ERROR=2 > WARN=1 > INFO=0）：日志窗口按它过滤，低于所选级别的行不显示。 */
  const logRank = (level: string) => (level === 'ERROR' ? 2 : level === 'WARN' ? 1 : 0)
  /** 轮询调试执行的状态 / 进度；到终态取一次报告，然后停。 */
  useEffect(() => {
    const id = debugRun?.id
    if (!id) {
      return
    }
    let timer = 0
    const tick = async () => {
      try {
        const rows = await http.get<{ id: number; status: string; progressPct?: number; progressJson?: string
          totalSamples?: number; errorRate?: number; avgRt?: number; avgTps?: number }[]>('/api/v1/executions')
        const row = (rows ?? []).find((item) => item.id === id)
        if (!row) {
          return
        }
        setDebugRun((prev) => (prev && prev.id === id ? {
          id, status: row.status, progressPct: row.progressPct, snapshot: row.progressJson,
          totalSamples: row.totalSamples, errorRate: row.errorRate, avgRt: row.avgRt, avgTps: row.avgTps,
        } : prev))
        if (DEBUG_DONE.includes(row.status)) {
          window.clearInterval(timer)
          void loadDebugReport(id)
        }
      } catch {
        /* 网络抖一下：下一轮再试 */
      }
    }
    void tick()
    timer = window.setInterval(tick, 2000)
    return () => window.clearInterval(timer)
  }, [debugRun?.id])
  /** 取调试执行的报告（报告可能比状态晚一拍回传：重试几次）。 */
  async function loadDebugReport(id: number) {
    for (let attempt = 0; attempt < 4; attempt++) {
      try {
        const data = await http.get<{ report?: unknown; samplers?: DebugSampler[]; errors?: DebugError[] }>(
          `/api/v1/executions/${id}/report`)
        if (data?.report) {
          setDebugReport({ samplers: data.samplers ?? [], errors: data.errors ?? [] })
          return
        }
      } catch {
        /* 报告还没回传：再等一下 */
      }
      await new Promise((resolve) => window.setTimeout(resolve, 1500))
    }
    setDebugReport({ samplers: [], errors: [] })
  }
  /** 停止调试执行 */
  async function stopDebug() {
    if (!debugRun) {
      return
    }
    try {
      await http.post(`${base}/executions/${debugRun.id}/stop`, {})
      pushLog('WARN', `已请求停止调试执行 #${debugRun.id}`)
    } catch (cause) {
      showError(cause)
    }
  }

  return {
    debugRun, setDebugRun, debugReport, setDebugReport, loadDebugReport, stopDebug,
    editorLog, setEditorLog, logOpen, setLogOpen, logLevel, setLogLevel, logHeight, setLogHeight, logResizeRef, logResizing, setLogResizing,
    pushLog, logRank,
  }
}

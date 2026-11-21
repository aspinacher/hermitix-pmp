import { useState } from 'react'
import type { AdvancedSettings } from './CapabilityOverride'
import { DEFAULT_ENGINE, DEFAULT_RESULT_SINK } from './scenarioModel'
import type { CsvDataSet, DomainBinding, EngineConfig, ResultSink, Variable } from './scenarioModel'

// **高级配置域的状态与处理器**（S-217Ⓑ 前置拆分，S-210 口径：只搬家不改行为）：
// settings / domains / csvDataSets / variables / resultSink / engine 六份状态与行内增删改，
// 从 PerfScenarioEditor.tsx 原样迁出为自定义 hook——由页面组件**无条件调用**，状态生命周期与钩子序不变。

export function useAdvancedConfig() {
  const [settings, setSettings] = useState<AdvancedSettings>({})
  const [domains, setDomains] = useState<DomainBinding[]>([])
  const [csvDataSets, setCsvDataSets] = useState<CsvDataSet[]>([])
  const [variables, setVariables] = useState<Record<string, Variable[]>>({ ENV: [], JMETER: [], SYSTEM: [] })
  /** 结果输出（自定义 JMeter 后端监听器）：把样本实时写到 MySQL / MQ / InfluxDB */
  const [resultSink, setResultSink] = useState<ResultSink>(DEFAULT_RESULT_SINK)
  /** 执行引擎版本选择（外部引擎）：JMeter / JDK 安装目录名；留空 = 用执行机默认 */
  const [engine, setEngine] = useState<EngineConfig>(DEFAULT_ENGINE)

  /** 某个文件对应的 CSV 设置行（非参数化文件返回 undefined） */
  function csvOf(fileId: number): CsvDataSet | undefined {
    return csvDataSets.find((item) => item.fileId === fileId)
  }

  /** 改参数化文件的 CSV 设置（行内开关；缺行时补一条，等保存时落库） */
  function updateCsv(fileId: number, patch: Partial<CsvDataSet>) {
    setCsvDataSets((prev) => (prev.some((item) => item.fileId === fileId)
      ? prev.map((item) => (item.fileId === fileId ? { ...item, ...patch } : item))
      : [...prev, { fileId, filename: patch.filename ?? '', split: false, includeHeader: false, ...patch }]))
  }

  /** 高级配置：本地增删行，点「保存」时一次性提交（与 MeterSphere 一致） */
  function addDomain() {
    setDomains((prev) => [...prev, { domain: '', ip: '', enabled: true }])
  }

  function updateDomain(index: number, patch: Partial<DomainBinding>) {
    setDomains((prev) => prev.map((row, i) => (i === index ? { ...row, ...patch } : row)))
  }

  function addVariable(kind: string) {
    setVariables((prev) => ({ ...prev, [kind]: [...(prev[kind] ?? []), { name: '', value: '', enabled: true }] }))
  }

  function updateVariable(kind: string, index: number, patch: Partial<Variable>) {
    setVariables((prev) => ({
      ...prev,
      [kind]: (prev[kind] ?? []).map((row, i) => (i === index ? { ...row, ...patch } : row)),
    }))
  }

  function removeVariable(kind: string, index: number) {
    setVariables((prev) => ({ ...prev, [kind]: (prev[kind] ?? []).filter((_, i) => i !== index) }))
  }

  return {
    settings, setSettings, domains, setDomains, csvDataSets, setCsvDataSets, variables, setVariables,
    resultSink, setResultSink, engine, setEngine, csvOf, updateCsv, addDomain, updateDomain, addVariable, updateVariable, removeVariable,
  }
}

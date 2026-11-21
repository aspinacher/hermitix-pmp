import { useCallback, useEffect, useMemo, useState } from 'react'
import {
  Button, Col, Empty, Input, InputNumber, Modal, Row, Select, Space, Table, Tag, Tooltip, TreeSelect,
  Typography, message,
} from 'antd'
import { CopyOutlined, DeleteOutlined, PlusOutlined } from '@ant-design/icons'
import type { PluginPageProps } from '@hermitix-orbit/plugin-ui'
import { ConceptHint, showError, fetchAll } from '@hermitix-orbit/plugin-ui'
import { toTreeSelectData } from './topoTree'
import type { TopoRow } from './topoTree'
import type { ScenarioOption, ThreadGroup, PressureRow, SceneUnitDraft, SceneScriptDraft } from './sceneTypes'
import { ERROR_OPTIONS, INHERIT_HINT, nextKey } from './sceneTypes'
import { FieldLabel } from './SceneField'

/**
 * **场景设计**编辑器（弹窗）——定义**一个测试场景**：由哪些脚本、按什么串/并行、用哪个引擎·资源池。
 *
 * <p><b>S-160</b>：场景**独立于编排**——这里没有触发方式 / 定时 / 执行 / 历史（那些是「场景编排」页的事），
 * 只描述场景自身。同一个场景可以被**多个编排**引用。</p>
 *
 * <p>四层模型：**场景编排 → 测试场景 → 测试脚本 → 测试单元**（引擎内，如 JMeter 线程组 / k6 executor——
 * 界面用中性名「测试单元」，不写死引擎专属词，S-106）。</p>
 *
 * <p><b>版面（S-146 重设计）</b>：每层**标题行只留「序号 + 名称 + 操作」**，其余属性放到**下一行带标签的属性条**；
 * 层次用**左侧色条 + 缩进**表达；说明收进标题旁 **ⓘ**。</p>
 *
 * <p>提交落到 `POST/PUT .../perf-scenes`：`scripts[]` 每项 = 一个**脚本**（`scenarioId` / `parallel` / `groups[]`），
 * 与后端 `PerfSceneHandler` 的形状一致。单元压力参数会**写穿**到脚本（`perf_group_pressure`，S-133 P1）。</p>
 */

interface Props {
  http: PluginPageProps['http']
  open: boolean
  canManage: boolean
  /** **编辑**已有场景时给 id（不给 = 新建） */
  sceneId?: number
  /** 新建时的默认脚本：从**脚本编辑页**「加入场景」调起时给 */
  seedScenarioId?: number
  seedScenarioName?: string
  seedGroups?: PressureRow[]
  seedParallel?: boolean
  onClose(): void
  /** 保存成功后回调（用于列表刷新 + 提示） */
  onSaved(label: string): void
}

/** 场景详情（编辑时拉回来填表） */
interface SceneDetail {
  id: number
  name: string
  description?: string
  scriptParallel?: number
  engine?: string
  runtime?: string
  poolId?: number
  delaySec?: number
  /** 绑定的**监控拓扑节点** id（S-198）：空 = 不绑定 */
  monitorNodeId?: number
  scripts?: {
    scenarioId: number, engine?: string, runtime?: string, poolId?: number, delaySec?: number,
    parallel?: boolean, waitSec?: number, groups?: SceneUnitDraft[]
  }[]
}

export default function PerfSceneEditor({
  http, open, canManage, sceneId, seedScenarioId, seedScenarioName, seedGroups, seedParallel, onClose, onSaved,
}: Props) {
  const [name, setName] = useState('')
  const [description, setDescription] = useState('')
  /** 场景**内脚本之间**的顺序 / 并行（S-142 P2） */
  const [scriptParallel, setScriptParallel] = useState(false)
  /** 引擎 / 运行时 / 资源池（场景级，S-133）：留空 = 继承编排默认 / 脚本自身 */
  const [engine, setEngine] = useState<string | undefined>(undefined)
  const [runtime, setRuntime] = useState<string | undefined>(undefined)
  const [poolId, setPoolId] = useState<number | undefined>(undefined)
  const [delaySec, setDelaySec] = useState<number | undefined>(undefined)
  /** 绑定的**监控拓扑节点**（S-198）：空 = 不绑定；绑任一节点即采集其**子树**下的主机 */
  const [monitorNodeId, setMonitorNodeId] = useState<number | undefined>(undefined)
  /** 监控拓扑扁平行（S-198，给 TreeSelect 拼树） */
  const [topoNodes, setTopoNodes] = useState<TopoRow[]>([])
  const [scripts, setScripts] = useState<SceneScriptDraft[]>([])
  const [scenarios, setScenarios] = useState<ScenarioOption[]>([])
  /** 引擎清单（数据驱动 `perf.engines`，S-133 三档分配用） */
  const [engines, setEngines] = useState<{ id: string; name: string; unitName?: string }[]>([])
  /** 资源池（项目独享 + 全局共享） */
  const [pools, setPools] = useState<{ id: number; name: string; scope: string }[]>([])
  const [busy, setBusy] = useState(false)

  /** 压力行 → 带 key 的单元行 */
  const toDraft = useCallback((rows: PressureRow[]): SceneUnitDraft[] => rows.map((row) => ({
    key: nextKey(),
    groupName: row.groupName,
    users: row.users,
    mode: row.mode || 'ITERATION',
    loops: row.loops,
    durationSec: row.durationSec,
    rampUpSec: row.rampUpSec,
    delaySec: row.delaySec,
    onError: row.onError || 'CONTINUE',
  })), [])

  /** 打开时初始化：**编辑**就拉详情填回来；**新建**则摆一个「当前脚本」的行。顺带拉候选清单。 */
  useEffect(() => {
    if (!open) {
      return
    }
    // 场景候选要**全部**：经 fetchAll 逐页取（服务端每页钳到 100，直接发 pageSize 200 会静默丢）
    fetchAll<ScenarioOption>(http, '/api/v1/scenarios')
      .then((list) => setScenarios(list))
      .catch(() => setScenarios([]))
    http.get<{ engines?: { id: string; name: string }[] }>('/api/v1/perf-settings')
      .then((settings) => setEngines(settings?.engines ?? []))
      .catch(() => setEngines([]))
    // P5/S-215 池合并：池在 ops_pool（PERF 域），经 ops 平台接口取（含全局与各项目 TYPE 档；
    // 绑他项目 TYPE 档会被保存校验 1004 拦下）
    http.get<{ id: number; name: string; scope: string }[]>('/api/v1/ops/pools?domain=PERF')
      .then((rows) => setPools(rows ?? []))
      .catch(() => setPools([]))
    http.get<TopoRow[]>('/api/v1/monitor-topology')
      .then((rows) => setTopoNodes(rows ?? []))
      .catch(() => setTopoNodes([]))
    if (!sceneId) {
      setName(seedScenarioName ? `${seedScenarioName}-场景` : '新场景')
      setDescription(seedScenarioName ? `由脚本「${seedScenarioName}」起` : '')
      setScriptParallel(false)
      setEngine(undefined)
      setRuntime(undefined)
      setPoolId(undefined)
      setDelaySec(undefined)
      setMonitorNodeId(undefined)
      setScripts([{
        key: nextKey(), scenarioId: seedScenarioId ?? null, parallel: seedParallel ?? true,
        groups: toDraft(seedGroups ?? []),
      }])
      return
    }
    setBusy(true)
    http.get<SceneDetail>(`/api/v1/perf-scenes/${sceneId}`)
      .then((detail) => {
        setName(detail.name)
        setDescription(detail.description ?? '')
        setScriptParallel(detail.scriptParallel === 1)
        setEngine(detail.engine)
        setRuntime(detail.runtime)
        setPoolId(detail.poolId)
        setDelaySec(detail.delaySec)
        setMonitorNodeId(detail.monitorNodeId)
        setScripts((detail.scripts ?? []).map((script) => ({
          key: nextKey(),
          scenarioId: script.scenarioId,
          engine: script.engine,
          runtime: script.runtime,
          poolId: script.poolId,
          delaySec: script.delaySec,
          parallel: script.parallel !== false,
          waitSec: script.waitSec,
          groups: (script.groups ?? []).map((unit) => ({ ...unit, key: nextKey() })),
        })))
      })
      .catch((cause: Error) => showError(cause))
      .finally(() => setBusy(false))
    // 只在「打开」这一刻初始化
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [open])

  /** 拉某个脚本的线程组 + 已保存的压力配置，合成单元行；并带回脚本的全部单元清单（S-157） */
  async function loadScenarioUnits(scenarioId: number): Promise<{ units: SceneUnitDraft[]; pool: ThreadGroup[] }> {
    const [groups, pressures] = await Promise.all([
      http.get<ThreadGroup[]>(`/api/v1/scenarios/${scenarioId}/thread-groups`).catch(() => [] as ThreadGroup[]),
      http.get<PressureRow[]>(`/api/v1/scenarios/${scenarioId}/group-pressures`).catch(() => [] as PressureRow[]),
    ])
    const saved = new Map((pressures ?? []).map((row) => [row.groupName, row]))
    return {
      units: (groups ?? []).map((group) => {
        const row = saved.get(group.name)
        return {
          key: nextKey(),
          groupName: group.name,
          users: row?.users ?? group.numThreads,
          mode: row?.mode ?? 'ITERATION',
          loops: row?.loops,
          durationSec: row?.durationSec ?? group.durationSec,
          rampUpSec: row?.rampUpSec ?? group.rampUpSec,
          delaySec: row?.delaySec,
          onError: row?.onError ?? 'CONTINUE',
        }
      }),
      pool: groups ?? [],
    }
  }

  function updateScript(index: number, patch: Partial<SceneScriptDraft>) {
    setScripts((prev) => prev.map((script, i) => (i === index ? { ...script, ...patch } : script)))
  }

  async function changeScenario(index: number, scenarioId: number) {
    updateScript(index, { scenarioId })
    setBusy(true)
    try {
      const loaded = await loadScenarioUnits(scenarioId)
      updateScript(index, { groups: loaded.units, pool: loaded.pool })
    } catch (cause) {
      showError(cause)
    } finally {
      setBusy(false)
    }
  }

  function copyScript(index: number) {
    setScripts((prev) => {
      const source = prev[index]
      const clone: SceneScriptDraft = {
        key: nextKey(),
        scenarioId: source.scenarioId,
        parallel: source.parallel,
        groups: source.groups.map((unit) => ({ ...unit, key: nextKey() })),
        pool: source.pool,
      }
      const next = [...prev]
      next.splice(index + 1, 0, clone)
      return next
    })
  }

  function addScript() {
    setScripts((prev) => [...prev, {
      key: nextKey(), scenarioId: null, parallel: true, groups: [],
    }])
  }

  function removeScript(index: number) {
    setScripts((prev) => (prev.length <= 1 ? prev : prev.filter((_, i) => i !== index)))
  }

  /** 上移 / 下移：脚本在场景内是**有顺序**的（S-160 编排那侧也一样能排） */
  function moveScript(index: number, delta: number) {
    setScripts((prev) => {
      const target = index + delta
      if (target < 0 || target >= prev.length) {
        return prev
      }
      const next = [...prev]
      const [moved] = next.splice(index, 1)
      next.splice(target, 0, moved)
      return next
    })
  }

  function updateUnit(scriptIndex: number, unitIndex: number, patch: Partial<SceneUnitDraft>) {
    setScripts((prev) => prev.map((script, i) => (i === scriptIndex
      ? { ...script, groups: script.groups.map((unit, j) => (j === unitIndex ? { ...unit, ...patch } : unit)) }
      : script)))
  }

  /** S-157：测试单元从脚本中「选用」——把选中的脚本线程组加入场景，名字不手填 */
  function addUnitsFromPool(scriptIndex: number, names: string[]) {
    setScripts((prev) => prev.map((script, i) => {
      if (i !== scriptIndex) return script
      const existing = new Set(script.groups.map((unit) => unit.groupName))
      const picked = (script.pool ?? []).filter((group) => names.includes(group.name) && !existing.has(group.name))
      if (picked.length === 0) return script
      return {
        ...script,
        groups: [...script.groups, ...picked.map((group) => ({
          key: nextKey(), groupName: group.name, users: group.numThreads, mode: 'ITERATION',
          loops: 1, durationSec: group.durationSec, rampUpSec: group.rampUpSec, delaySec: 0, onError: 'CONTINUE',
        }))],
      }
    }))
  }

  function addUnit(scriptIndex: number) {
    setScripts((prev) => prev.map((script, i) => (i === scriptIndex
      ? {
        ...script,
        groups: [...script.groups, {
          key: nextKey(), groupName: `单元${script.groups.length + 1}`, users: 1, mode: 'ITERATION',
          loops: 1, rampUpSec: 0, delaySec: 0, onError: 'CONTINUE',
        }],
      }
      : script)))
  }

  function removeUnit(scriptIndex: number, unitIndex: number) {
    setScripts((prev) => prev.map((script, i) => (i === scriptIndex
      ? { ...script, groups: script.groups.filter((_, j) => j !== unitIndex) }
      : script)))
  }

  /** 脚本下拉：本项目的脚本（当前脚本置前） */
  const scenarioOptions = [...scenarios]
    .sort((left, right) => (left.id === seedScenarioId ? -1 : right.id === seedScenarioId ? 1 : 0))
    .map((scenario) => ({
      value: scenario.id,
      label: scenario.id === seedScenarioId ? `${scenario.name}（当前）` : scenario.name,
    }))

  /** 监控拓扑 → TreeSelect 树（S-198） */
  const topoTreeData = useMemo(() => toTreeSelectData(topoNodes), [topoNodes])

  async function submit() {
    if (!name.trim()) {
      message.warning('请填写场景名称')
      return
    }
    if (scripts.some((script) => !script.scenarioId)) {
      message.warning('每个脚本行都要选一个脚本')
      return
    }
    setBusy(true)
    try {
      const body = {
        name: name.trim(),
        description,
        scriptParallel: scriptParallel ? 1 : 0,
        engine: engine || undefined,
        runtime: runtime || undefined,
        poolId: poolId ?? undefined,
        delaySec: delaySec ?? 0,
        monitorNodeId: monitorNodeId ?? undefined,
        scripts: scripts.map((script) => ({
          scenarioId: script.scenarioId,
          engine: script.engine || undefined,
          runtime: script.runtime || undefined,
          poolId: script.poolId ?? undefined,
          delaySec: script.delaySec ?? 0,
          parallel: script.parallel,
          waitSec: script.waitSec ?? 0,
          groups: script.groups.map((unit) => ({
            groupName: unit.groupName,
            engine: unit.engine || undefined,
            users: unit.users,
            mode: unit.mode,
            loops: unit.loops,
            durationSec: unit.durationSec,
            rampUpSec: unit.rampUpSec,
            delaySec: unit.delaySec,
            onError: unit.onError,
            waitSec: unit.waitSec ?? 0,
          })),
        })),
      }
      if (sceneId) {
        await http.put(`/api/v1/perf-scenes/${sceneId}`, body)
      } else {
        await http.post('/api/v1/perf-scenes', body)
      }
      message.success(sceneId ? `已保存场景（${scripts.length} 个脚本）` : `已创建场景（${scripts.length} 个脚本）`)
      onSaved(sceneId ? '已保存' : '已创建')
      onClose()
    } catch (cause) {
      showError(cause)
    } finally {
      setBusy(false)
    }
  }

  /** S-106：按脚本引擎显示它对「测试单元」的自称（未声明 → 通用「测试单元」） */
  const engineUnitLabel = (engineCode?: string) => {
    const declared = engines.find((item) => item.id === engineCode)?.unitName?.trim()
    return declared ? `测试单元（${declared}）` : '测试单元'
  }

  const unitColumns = (scriptIndex: number) => [
    {
      title: engineUnitLabel(scripts[scriptIndex]?.engine), key: 'groupName', width: 160, fixed: 'left' as const,
      render: (_: unknown, unit: SceneUnitDraft, index: number) => (
        <Input value={unit.groupName} disabled={!canManage}
          onChange={(event) => updateUnit(scriptIndex, index, { groupName: event.target.value })} />
      ),
    },
    {
      title: '并发用户数', key: 'users', width: 100,
      render: (_: unknown, unit: SceneUnitDraft, index: number) => (
        <InputNumber min={1} style={{ width: '100%' }} value={unit.users} disabled={!canManage}
          onChange={(value) => updateUnit(scriptIndex, index, { users: value ?? undefined })} />
      ),
    },
    {
      title: '执行方式', key: 'mode', width: 120,
      render: (_: unknown, unit: SceneUnitDraft, index: number) => (
        <Select style={{ width: '100%' }} value={unit.mode} disabled={!canManage}
          options={[{ value: 'ITERATION', label: '迭代次数' }, { value: 'DURATION', label: '持续时间' }]}
          onChange={(value: string) => updateUnit(scriptIndex, index, { mode: value })} />
      ),
    },
    {
      title: '执行量', key: 'amount', width: 130,
      render: (_: unknown, unit: SceneUnitDraft, index: number) => (unit.mode === 'DURATION' ? (
        <Tooltip title="持续时间（秒）">
          <InputNumber min={1} style={{ width: '100%' }} value={unit.durationSec} disabled={!canManage}
            onChange={(value) => updateUnit(scriptIndex, index, { durationSec: value ?? undefined })} />
        </Tooltip>
      ) : (
        <Tooltip title="迭代次数">
          <InputNumber min={1} style={{ width: '100%' }} value={unit.loops} disabled={!canManage}
            onChange={(value) => updateUnit(scriptIndex, index, { loops: value ?? undefined })} />
        </Tooltip>
      )),
    },
    {
      title: '加载时长(秒)', key: 'ramp', width: 140,
      render: (_: unknown, unit: SceneUnitDraft, index: number) => (
        <InputNumber min={0} style={{ width: '100%' }} value={unit.rampUpSec} disabled={!canManage}
          onChange={(value) => updateUnit(scriptIndex, index, { rampUpSec: value ?? undefined })} />
      ),
    },
    {
      title: '延时启动(秒)', key: 'delay', width: 120,
      render: (_: unknown, unit: SceneUnitDraft, index: number) => (
        <InputNumber min={0} style={{ width: '100%' }} value={unit.delaySec} disabled={!canManage}
          onChange={(value) => updateUnit(scriptIndex, index, { delaySec: value ?? undefined })} />
      ),
    },
    {
      title: '出错处理', key: 'onError', width: 160,
      render: (_: unknown, unit: SceneUnitDraft, index: number) => (
        <Select style={{ width: '100%' }} value={unit.onError} disabled={!canManage}
          options={ERROR_OPTIONS}
          onChange={(value: string) => updateUnit(scriptIndex, index, { onError: value })} />
      ),
    },
    {
      title: '操作', key: 'actions', width: 60, fixed: 'right' as const,
      render: (_: unknown, __: SceneUnitDraft, index: number) => (canManage && (
        <Button type="link" danger icon={<DeleteOutlined />} onClick={() => removeUnit(scriptIndex, index)} />
      )),
    },
  ]

  return (
    <Modal
      title={<span>{sceneId ? '编辑场景' : '新建场景'} <ConceptHint text="场景＝由哪些脚本、脚本之间顺序还是并行、用哪个引擎·资源池。场景独立于编排——这里没有触发/定时/执行，那些在「场景编排」页；同一个场景可被多个编排引用。引擎与资源池就近覆盖：脚本 > 场景（留空＝继承）。" /></span>}
      open={open}
      onCancel={onClose}
      width={1080}
      destroyOnHidden
      confirmLoading={busy}
      okText={sceneId ? '保存' : '创建场景'}
      cancelText="取消"
      okButtonProps={{ disabled: !canManage }}
      onOk={() => void submit()}
    >
      <Space orientation="vertical" size={12} style={{ display: 'flex' }}>
        <Row gutter={12}>
          <Col span={8}>
            <Typography.Text>场景名称</Typography.Text>
            <Input style={{ marginTop: 4 }} value={name} placeholder="如 登录链路场景"
              onChange={(event) => setName(event.target.value)} />
          </Col>
          <Col span={5}>
            <FieldLabel hint="本场景内多个脚本之间：顺序跑完一个再跑下一个，还是并行一起跑">脚本执行方式</FieldLabel>
            <Select style={{ width: '100%' }} value={scriptParallel} disabled={!canManage}
              options={[{ value: false, label: '顺序执行' }, { value: true, label: '并行执行（待并发）' }]}
              onChange={(value: boolean) => setScriptParallel(value)} />
          </Col>
          <Col span={4}>
            <FieldLabel hint={INHERIT_HINT}>引擎</FieldLabel>
            <Select style={{ width: '100%' }} allowClear placeholder="继承" value={engine} disabled={!canManage}
              options={engines.map((item) => ({ value: item.id, label: item.name }))}
              onChange={(value?: string) => setEngine(value)} />
          </Col>
          <Col span={3}>
            <FieldLabel hint={INHERIT_HINT}>运行时</FieldLabel>
            <Input allowClear placeholder="继承" value={runtime} disabled={!canManage}
              onChange={(event) => setRuntime(event.target.value || undefined)} />
          </Col>
          <Col span={3}>
            <FieldLabel hint={INHERIT_HINT}>资源池</FieldLabel>
            <Select style={{ width: '100%' }} allowClear placeholder="继承" value={poolId} disabled={!canManage}
              options={pools.map((pool) => ({ value: pool.id, label: `${pool.scope === 'GLOBAL' ? '【全局】' : ''}${pool.name}` }))}
              onChange={(value?: number) => setPoolId(value)} />
          </Col>
          <Col span={1}>
            <FieldLabel>延时</FieldLabel>
            <InputNumber style={{ width: '100%' }} min={0} value={delaySec} disabled={!canManage}
              onChange={(value) => setDelaySec((value as number) ?? undefined)} />
          </Col>
        </Row>

        <Row gutter={12}>
          <Col span={16}>
            <FieldLabel>场景描述</FieldLabel>
            <Input value={description} placeholder="这个场景是干什么的"
              onChange={(event) => setDescription(event.target.value)} />
          </Col>
          <Col span={8}>
            <FieldLabel hint="被测系统的监控拓扑节点（在「监控配置」页维护）。绑任一节点＝执行时采集它【子树】下的全部主机；留空＝不采集。">
              被监控系统
            </FieldLabel>
            <TreeSelect
              style={{ width: '100%' }}
              allowClear
              treeDefaultExpandAll
              showSearch
              treeNodeFilterProp="title"
              placeholder="不绑定"
              value={monitorNodeId}
              disabled={!canManage}
              treeData={topoTreeData}
              onChange={(value?: number) => setMonitorNodeId(value)}
            />
          </Col>
        </Row>

        {/* 脚本行（缩进 + 左色条，层次一眼可辨） */}
        <div style={{ paddingLeft: 10, borderLeft: '3px solid #1677ff' }}>
          {scripts.map((script, scriptIndex) => (
            <div key={script.key}
              style={{ background: '#fafafa', border: '1px solid #f0f0f0', borderRadius: 6, padding: '8px 10px', marginBottom: 8 }}>
              <Row align="middle" gutter={8}>
                <Col flex="none"><Tag>测试脚本 {scriptIndex + 1}</Tag></Col>
                <Col flex="auto">
                  <Select size="small" style={{ width: '100%' }} value={script.scenarioId ?? undefined} disabled={!canManage}
                    options={scenarioOptions} placeholder="选择脚本" showSearch optionFilterProp="label"
                    onChange={(value: number) => void changeScenario(scriptIndex, value)} />
                </Col>
                <Col flex="none">
                  {script.scenarioId === seedScenarioId && <Tag color="blue">当前脚本</Tag>}
                  <Tooltip title="上移">
                    <Button size="small" disabled={scriptIndex === 0 || !canManage}
                      onClick={() => moveScript(scriptIndex, -1)}>↑</Button>
                  </Tooltip>
                  <Tooltip title="下移">
                    <Button size="small" disabled={scriptIndex === scripts.length - 1 || !canManage}
                      onClick={() => moveScript(scriptIndex, 1)}>↓</Button>
                  </Tooltip>
                  {canManage && (
                    <Tooltip title="复制成新脚本">
                      <Button size="small" icon={<CopyOutlined />} onClick={() => copyScript(scriptIndex)}>复制</Button>
                    </Tooltip>
                  )}
                  {canManage && (
                    <Button size="small" danger icon={<DeleteOutlined />} disabled={scripts.length <= 1}
                      onClick={() => removeScript(scriptIndex)} />
                  )}
                </Col>
              </Row>
              <Row gutter={12} style={{ marginTop: 6 }}>
                <Col span={5}>
                  <FieldLabel hint="该脚本内多个单元（JMX 线程组 / k6 executor…）之间：并行还是顺序">单元执行方式</FieldLabel>
                  <Select size="small" style={{ width: '100%' }} value={script.parallel} disabled={!canManage}
                    options={[{ value: true, label: '并行' }, { value: false, label: '顺序' }]}
                    onChange={(value: boolean) => updateScript(scriptIndex, { parallel: value })} />
                </Col>
                <Col span={4}>
                  <FieldLabel hint={INHERIT_HINT}>引擎</FieldLabel>
                  <Select size="small" style={{ width: '100%' }} allowClear placeholder="继承" value={script.engine} disabled={!canManage}
                    options={engines.map((item) => ({ value: item.id, label: item.name }))}
                    onChange={(value?: string) => updateScript(scriptIndex, { engine: value })} />
                </Col>
                <Col span={4}>
                  <FieldLabel hint={INHERIT_HINT}>运行时</FieldLabel>
                  <Input size="small" allowClear placeholder="继承" value={script.runtime} disabled={!canManage}
                    onChange={(event) => updateScript(scriptIndex, { runtime: event.target.value || undefined })} />
                </Col>
                <Col span={4}>
                  <FieldLabel hint={INHERIT_HINT}>资源池</FieldLabel>
                  <Select size="small" style={{ width: '100%' }} allowClear placeholder="继承" value={script.poolId} disabled={!canManage}
                    options={pools.map((pool) => ({ value: pool.id, label: `${pool.scope === 'GLOBAL' ? '【全局】' : ''}${pool.name}` }))}
                    onChange={(value?: number) => updateScript(scriptIndex, { poolId: value })} />
                </Col>
                <Col span={3}>
                  <FieldLabel>延时启动(秒)</FieldLabel>
                  <InputNumber size="small" style={{ width: '100%' }} min={0} value={script.delaySec} disabled={!canManage}
                    onChange={(value) => updateScript(scriptIndex, { delaySec: (value as number) ?? undefined })} />
                </Col>
              </Row>

              <div style={{ marginTop: 8 }}>
                {script.groups.length === 0 ? (
                  <Empty image={Empty.PRESENTED_IMAGE_SIMPLE} description="该脚本还没有测试单元" />
                ) : (
                  <Table rowKey="key" size="small" dataSource={script.groups} pagination={false} columns={unitColumns(scriptIndex)} />
                )}
                {canManage && (script.pool?.length ?? 0) > 0 && (
                  <Select mode="multiple" style={{ width: '100%', marginTop: 8 }} allowClear
                    placeholder="S-157：从脚本的测试单元中选择添加（不手填名字）"
                    options={(script.pool ?? [])
                      .filter((group) => !script.groups.some((unit) => unit.groupName === group.name))
                      .map((group) => ({ value: group.name, label: `${group.name}（并发 ${group.numThreads}）` }))}
                    onChange={(values: string[]) => { if (values.length > 0) addUnitsFromPool(scriptIndex, values) }}
                  />
                )}
                {canManage && (
                  <Button type="dashed" block icon={<PlusOutlined />} style={{ marginTop: 8 }}
                    onClick={() => addUnit(scriptIndex)}>手动添加测试单元（S-217Ⓒ 通用口：k6 等无元件树脚本）</Button>
                )}
              </div>
            </div>
          ))}
          {canManage && (
            <Button type="dashed" block icon={<PlusOutlined />} onClick={addScript}>添加脚本</Button>
          )}
        </div>
      </Space>
    </Modal>
  )
}

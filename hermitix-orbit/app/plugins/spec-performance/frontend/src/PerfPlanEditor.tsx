import { useEffect, useState } from 'react'
import {
  AutoComplete, Button, Col, DatePicker, Input, InputNumber, Modal, Row, Select, Space, Tag, Tooltip, Typography, message,
} from 'antd'
import { DeleteOutlined, PlusOutlined } from '@ant-design/icons'
import type { PluginPageProps } from '@hermitix-orbit/plugin-ui'
import { ConceptHint, showError } from '@hermitix-orbit/plugin-ui'

/**
 * **场景编排**编辑器（弹窗）——把**已定义好的场景**组合成一条执行调度。
 *
 * <p><b>S-160</b>：编排**引用**场景（`perf_orch_scene`），**不拥有**它们——场景自身在「场景设计」页定义。
 * 编排只决定「跑哪些场景、什么顺序、与前一个串还是并行、各等多久」，外加触发方式（手动 / 定时一次 / cron）。</p>
 *
 * <pre>
 * 编排名称 [__]  测试目的 [▾]  触发方式 [▾]
 * ┌ 场景 1   [选择场景 ▾]   与前场景[串/并行]  等待[0]秒        [↑][↓][删除] ┐
 * ┌ 场景 2   [选择场景 ▾]   与前场景[串/并行]  等待[0]秒        [↑][↓][删除] ┐
 * [+ 添加场景]
 * </pre>
 *
 * <p>提交落到 `POST/PUT .../perf-plans`：`scenes[]` 每项 = `{sceneId, mode, waitSec}`，
 * 与后端 `PerfPlanSave` / `PerfPlanDetail` / `PerfPlanRun` 的形状一致。</p>
 */
export interface OrchSceneDraft {
  key: number
  sceneId: number | null
  /** 与**前一个场景**的关系：SERIAL（等它跑完）/ PARALLEL（与它同跑·待并发） */
  mode: 'SERIAL' | 'PARALLEL'
  /** 与前一个场景之间的**等待时长**（秒） */
  waitSec?: number
}

/** 场景候选（来自「场景设计」页） */
interface SceneOption { id: number; name: string; scriptCount?: number }

/** 编排详情（编辑时拉回来填表） */
interface PlanDetail {
  name: string
  description?: string
  /** 测试目的（本项目字典的策略名，S-138） */
  purpose?: string
  triggerType?: string
  cronExpression?: string
  scheduledAt?: string
  scenes?: { sceneId: number, sceneName?: string, mode?: string, waitSec?: number }[]
}

let keySeed = 1
const nextKey = () => keySeed++

interface Props {
  http: PluginPageProps['http']
  open: boolean
  canManage: boolean
  /** **编辑**已有编排时给 id（不给 = 新建） */
  planId?: number
  /** 新建时的默认场景（从「场景设计」页调起时给） */
  seedSceneId?: number
  seedSceneName?: string
  onClose(): void
  /** 保存成功后回调 */
  onCreated(label: string): void
}

export default function PerfPlanEditor({
  http, open, canManage, planId, seedSceneId, seedSceneName, onClose, onCreated,
}: Props) {
  const [name, setName] = useState('')
  const [description, setDescription] = useState('')
  /** 测试目的（本项目字典；S-138）——可自由填 */
  const [purpose, setPurpose] = useState('')
  const [purposeOptions, setPurposeOptions] = useState<string[]>([])
  const [triggerType, setTriggerType] = useState('MANUAL')
  const [scheduledAt, setScheduledAt] = useState<string | undefined>(undefined)
  const [cron, setCron] = useState('')
  const [scenes, setScenes] = useState<OrchSceneDraft[]>([])
  const [sceneOptions, setSceneOptions] = useState<SceneOption[]>([])
  const [busy, setBusy] = useState(false)

  /** 打开时初始化：**编辑**就拉详情填回来；**新建**则摆一个「当前场景」；顺带拉场景候选与目的字典。 */
  useEffect(() => {
    if (!open) {
      return
    }
    http.get<SceneOption[]>('/api/v1/perf-scenes')
      .then((list) => setSceneOptions(list ?? []))
      .catch(() => setSceneOptions([]))
    http.get<{ name: string }[]>('/api/v1/test-purposes')
      .then((list) => setPurposeOptions((list ?? []).map((item) => item.name)))
      .catch(() => setPurposeOptions([]))
    if (!planId) {
      setName(seedSceneName ? `${seedSceneName}-编排` : '新编排')
      setDescription(seedSceneName ? `由场景「${seedSceneName}」起` : '')
      setPurpose('')
      setTriggerType('MANUAL')
      setScheduledAt(undefined)
      setCron('')
      setScenes([{ key: nextKey(), sceneId: seedSceneId ?? null, mode: 'SERIAL', waitSec: 0 }])
      return
    }
    setBusy(true)
    http.get<PlanDetail>(`/api/v1/perf-plans/${planId}`)
      .then((detail) => {
        setName(detail.name)
        setDescription(detail.description ?? '')
        setPurpose(detail.purpose ?? '')
        setTriggerType(detail.triggerType ?? 'MANUAL')
        setScheduledAt(detail.scheduledAt)
        setCron(detail.cronExpression ?? '')
        setScenes((detail.scenes ?? []).map((scene) => ({
          key: nextKey(),
          sceneId: scene.sceneId,
          mode: scene.mode === 'PARALLEL' ? 'PARALLEL' : 'SERIAL',
          waitSec: scene.waitSec,
        })))
      })
      .catch((cause: Error) => showError(cause))
      .finally(() => setBusy(false))
    // 只在「打开」这一刻初始化
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [open])

  function updateScene(index: number, patch: Partial<OrchSceneDraft>) {
    setScenes((prev) => prev.map((scene, i) => (i === index ? { ...scene, ...patch } : scene)))
  }

  function addScene() {
    setScenes((prev) => [...prev, { key: nextKey(), sceneId: null, mode: 'SERIAL', waitSec: 0 }])
  }

  function removeScene(index: number) {
    setScenes((prev) => (prev.length <= 1 ? prev : prev.filter((_, i) => i !== index)))
  }

  /** 上移 / 下移：**编排的顺序**就是这个数组的顺序（用户第 5 条：要能自由调整排队顺序） */
  function moveScene(index: number, delta: number) {
    setScenes((prev) => {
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

  /** 场景下拉：本项目的场景（当前场景置前），label 带脚本数便于判断 */
  const selectOptions = [...sceneOptions]
    .sort((left, right) => (left.id === seedSceneId ? -1 : right.id === seedSceneId ? 1 : 0))
    .map((scene) => ({
      value: scene.id,
      label: `${scene.name}${scene.id === seedSceneId ? '（当前）' : ''}（${scene.scriptCount ?? 0} 脚本）`,
    }))

  async function submit() {
    if (!name.trim()) {
      message.warning('请填写编排名称')
      return
    }
    if (scenes.some((scene) => !scene.sceneId)) {
      message.warning('每行都要选一个场景')
      return
    }
    if (triggerType === 'ONCE' && !scheduledAt) {
      message.warning('请选择运行时间')
      return
    }
    if (triggerType === 'CRON' && !cron.trim()) {
      message.warning('请填写 cron 表达式')
      return
    }
    setBusy(true)
    try {
      const body = {
        name: name.trim(),
        description,
        purpose,
        triggerType,
        cronExpression: triggerType === 'CRON' ? cron.trim() : undefined,
        scheduledAt: triggerType === 'ONCE' ? scheduledAt : undefined,
        scenes: scenes.map((scene) => ({
          sceneId: scene.sceneId,
          mode: scene.mode,
          waitSec: scene.waitSec ?? 0,
        })),
      }
      if (planId) {
        await http.put(`/api/v1/perf-plans/${planId}`, body)
      } else {
        await http.post('/api/v1/perf-plans', body)
      }
      const label = triggerType === 'ONCE' && scheduledAt
        ? scheduledAt
        : triggerType === 'CRON' ? `cron ${cron}` : (planId ? '已保存' : '已创建编排')
      onCreated(label)
      message.success(planId
        ? `已保存编排（${scenes.length} 个场景）`
        : `已创建编排（${scenes.length} 个场景）：到点执行后的记录会出现在「测试记录」里`)
      onClose()
    } catch (cause) {
      showError(cause)
    } finally {
      setBusy(false)
    }
  }

  return (
    <Modal
      title={<span>{planId ? '编辑场景编排' : '场景编排'} <ConceptHint text="编排＝把已定义好的场景组合成一条执行调度：跑哪些场景、什么顺序、与前一个场景串还是并行、各等多久，外加触发方式。场景自身在「场景设计」页定义，同一个场景可被多个编排引用；两级「并行」都待执行机多引擎并发（V2-1），未就位时执行会被显式拒绝。" /></span>}
      open={open}
      onCancel={onClose}
      width={960}
      destroyOnHidden
      confirmLoading={busy}
      okText={planId ? '保存' : '创建编排'}
      cancelText="取消"
      okButtonProps={{ disabled: !canManage }}
      onOk={() => void submit()}
    >
      <Space orientation="vertical" size={12} style={{ display: 'flex' }}>
        <Row gutter={12}>
          <Col span={8}>
            <Typography.Text>编排名称</Typography.Text>
            <Input style={{ marginTop: 4 }} value={name} placeholder="如 夜间基准压测"
              onChange={(event) => setName(event.target.value)} />
          </Col>
          <Col span={6}>
            <Typography.Text>测试目的</Typography.Text>
            <AutoComplete
              style={{ width: '100%', marginTop: 4 }}
              value={purpose}
              onChange={(value) => setPurpose(value ?? '')}
              placeholder="未分类"
              allowClear
              options={purposeOptions.map((item) => ({ value: item }))}
              filterOption={(input, option) => (option?.value ?? '').includes(input)}
            />
          </Col>
          <Col span={5}>
            <Typography.Text>触发方式</Typography.Text>
            <Select style={{ width: '100%', marginTop: 4 }} value={triggerType} onChange={setTriggerType}
              options={[
                { value: 'MANUAL', label: '立即执行（手动点执行）' },
                { value: 'ONCE', label: '指定时间执行' },
                { value: 'CRON', label: '定时执行（cron 循环）' },
              ]} />
          </Col>
          <Col span={5}>
            {triggerType === 'ONCE' && (
              <>
                <Typography.Text>运行时间</Typography.Text>
                <DatePicker showTime style={{ width: '100%', marginTop: 4 }} format="YYYY-MM-DD HH:mm"
                  onChange={(value) => setScheduledAt(value ? value.format('YYYY-MM-DD HH:mm:ss') : undefined)} />
              </>
            )}
            {triggerType === 'CRON' && (
              <>
                <Typography.Text>Cron 表达式</Typography.Text>
                <Input style={{ marginTop: 4 }} value={cron} placeholder="0 0 2 * * ?（每天 02:00）"
                  onChange={(event) => setCron(event.target.value)} />
              </>
            )}
          </Col>
        </Row>

        <Row>
          <Col span={24}>
            <Typography.Text>编排描述</Typography.Text>
            <Input style={{ marginTop: 4 }} value={description} placeholder="这次编排是干什么的"
              onChange={(event) => setDescription(event.target.value)} />
          </Col>
        </Row>

        {/* 引用的场景（顺序 = 这段数组的顺序） */}
        <div style={{ paddingLeft: 10, borderLeft: '3px solid #1677ff' }}>
          {scenes.map((scene, index) => (
            <Row key={scene.key} align="middle" gutter={8} style={{ marginBottom: 8 }}
              wrap={false}>
              <Col flex="none"><Tag color="blue">场景 {index + 1}</Tag></Col>
              <Col flex="auto">
                <Select size="small" style={{ width: '100%' }} value={scene.sceneId ?? undefined} disabled={!canManage}
                  options={selectOptions} placeholder="选择场景" showSearch optionFilterProp="label"
                  onChange={(value: number) => updateScene(index, { sceneId: value })} />
              </Col>
              <Col flex="none">
                <Select size="small" style={{ width: 150 }} value={scene.mode} disabled={index === 0 || !canManage}
                  options={[
                    { value: 'SERIAL', label: '与前场景顺序' },
                    { value: 'PARALLEL', label: '与前场景并行（待并发）' },
                  ]}
                  onChange={(value: 'SERIAL' | 'PARALLEL') => updateScene(index, { mode: value })} />
              </Col>
              <Col flex="none">
                <InputNumber size="small" min={0} style={{ width: 110 }} addonBefore="等待" addonAfter="秒"
                  value={scene.waitSec} disabled={index === 0 || !canManage}
                  onChange={(value) => updateScene(index, { waitSec: (value as number) ?? 0 })} />
              </Col>
              <Col flex="none">
                <Tooltip title="上移"><Button size="small" disabled={index === 0 || !canManage}
                  onClick={() => moveScene(index, -1)}>↑</Button></Tooltip>
                <Tooltip title="下移"><Button size="small" disabled={index === scenes.length - 1 || !canManage}
                  onClick={() => moveScene(index, 1)}>↓</Button></Tooltip>
                <Button size="small" danger icon={<DeleteOutlined />} disabled={scenes.length <= 1 || !canManage}
                  onClick={() => removeScene(index)} />
              </Col>
            </Row>
          ))}
          {canManage && (
            <Button type="dashed" block icon={<PlusOutlined />} onClick={addScene}>添加场景</Button>
          )}
        </div>
      </Space>
    </Modal>
  )
}

import { useEffect, useState } from 'react'
import { Button, Modal, Select, Space, Tag, Typography } from 'antd'
import type { PluginPageProps } from '@hermitix-orbit/plugin-ui'
import { showError } from '@hermitix-orbit/plugin-ui'

/**
 * **设备一键探测**（S-186 §六 第 5 步收尾）。
 *
 * <p>探测动作的**数据行**（`probe.docker` / `probe.kubectl`，CHECK 类）S-189 已种进动作库；
 * 本件补的是**触发入口**：设备行点「探测」→ 幂等建一条单步编排（`device-probe-{id}`）→
 * 跑 → 轮询 → 把**状态与输出**摆出来。验收口径是「探测跑通，**或明确失败原因**」——
 * 探测不过就 FAILED，输出原样给人看，**平台不替人判**（S-188 的教训）。</p>
 *
 * <p>**探测命令从哪台机器发起**：集群端点不是一台可登录的机器，命令必须跑在
 * 「能摸到端点」的机器上——默认选**本机同步执行**的设备（如「平台本机」），
 * 允许改选任何已登记设备（比如一台装了 kubectl 的跳板机）。平台不猜、用户可改。</p>
 *
 * <p>**按稳定键引用动作**（S-234 P2）：接入方式 → 探测动作的映射在这里，
 * 编排名用 `device-probe-{id}` 而非中文名（换语言 / 改名不炸，mock 侧的同款教训）。
 * 单独成文件：OpsDevices 已在 500 行 ratchet 基线上（600），只许降不许升（S-210 规矩）。</p>
 */

/** 对 OpsDevices 的 Device 结构化兼容（只要这几列），不引入反向依赖。 */
interface DeviceRef {
  id: number
  name: string
  deviceType?: string
  access?: string
  localExec?: number
  deviceParams?: string
}

/** 接入方式 → 探测动作稳定键（探测手段是**数据**，前端只按类型映射，不写命令）。 */
const PROBE_BY_ACCESS: Record<string, string> = {
  DOCKER: 'probe.docker',
  K8S: 'probe.kubectl',
}

/** 该设备的接入方式有没有对应的探测动作；设备页签据此显隐「探测」入口。 */
export function probeCodeForAccess(access?: string): string | undefined {
  return access ? PROBE_BY_ACCESS[access] : undefined
}

/** 轮询运行结果（LOCAL 同步跑完即终态；REMOTE 等 agent，超时返回 null——照 mockOps 同法）。 */
async function pollRun(http: PluginPageProps['http'], runId: number, tries = 24) {
  for (let i = 0; i < tries; i++) {
    const run = await http.get<RunView>(`/api/v1/ops/runs/${runId}`)
    if (run.status === 'SUCCESS' || run.status === 'FAILED' || run.status === 'PARTIAL') {
      return run
    }
    await new Promise((resolve) => setTimeout(resolve, 2500))
  }
  return null
}

/** 运行详情（探测只关心状态与步骤输出）。 */
interface RunView {
  status: string
  steps?: { status?: string; output?: string }[]
}

interface ProbeResult {
  status: string
  /** 各步骤输出拼合（后端已截断）；FAILED 时它就是「明确失败原因」。 */
  output: string
}

export interface ProbeDeviceModalProps {
  http: PluginPageProps['http']
  open: boolean
  device: DeviceRef | null
  /** 目标机候选（页签里已有的一份列表，不再重复拉）。 */
  devices: DeviceRef[]
  onClose: () => void
}

export default function ProbeDeviceModal({ http, open, device, devices, onClose }: ProbeDeviceModalProps) {
  const [targetId, setTargetId] = useState<number | undefined>()
  const [running, setRunning] = useState(false)
  const [result, setResult] = useState<ProbeResult | null>(null)

  // 打开即复位，并默认选「本机同步执行」的设备（探测命令从那台机器发起）
  useEffect(() => {
    if (open) {
      setResult(null)
      setTargetId(devices.find((row) => row.localExec)?.id)
    }
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [open])

  async function run() {
    if (!device) {
      return
    }
    const code = probeCodeForAccess(device.access)
    if (!code) {
      return
    }
    const target = targetId ?? devices.find((row) => row.localExec)?.id
    if (!target) {
      showError(new Error('先选一台发起探测的机器（没有就先登记「平台本机」设备）——集群端点不是可登录的机器'))
      return
    }
    setRunning(true)
    setResult(null)
    try {
      const actions = await http.get<{ id: number; code?: string }[]>('/api/v1/ops/actions')
      const action = actions.find((row) => row.code === code)
      if (!action) {
        throw new Error(`找不到探测动作「${code}」——先打开一次「运维中心 › 动作」让内置动作种入`)
      }
      // 设备的接入参数就是动作参数（如 kubectl 的 {上下文}）——JSON 文本列，先解析
      let params: Record<string, string> = {}
      try {
        const parsed = JSON.parse(device.deviceParams ?? '{}') as unknown
        if (parsed && typeof parsed === 'object' && !Array.isArray(parsed)) {
          for (const [key, value] of Object.entries(parsed as Record<string, unknown>)) {
            params[key] = String(value ?? '')
          }
        }
      } catch {
        params = {}
      }
      const steps = [{ seq: 1, actionId: action.id, nodeId: target, timeoutSec: 120, params }]
      const pipelineName = `device-probe-${device.id}`
      const pipelines = await http.get<{ id: number; name: string }[]>('/api/v1/ops/pipelines')
      const existing = pipelines.find((row) => row.name === pipelineName)?.id
      const pipelineId = existing
        ? (await http.put<{ id: number }>(`/api/v1/ops/pipelines/${existing}`, { name: pipelineName, steps })).id ?? existing
        : (await http.post<{ id: number }>('/api/v1/ops/pipelines', { name: pipelineName, steps })).id
      const run0 = await http.post<{ runId: number }>(`/api/v1/ops/pipelines/${pipelineId}/run`)
      if (!run0.runId) {
        setResult({ status: 'PENDING', output: '已下发、等执行机领取（agent PULL 通道）——稍后去「场景编排」页看明细' })
        return
      }
      const final = await pollRun(http, run0.runId)
      if (!final) {
        setResult({ status: 'RUNNING', output: '等不到收敛（REMOTE 未回）——去「场景编排」页看明细' })
        return
      }
      const output = (final.steps ?? []).map((step) => step.output ?? '').filter(Boolean).join('\n')
      setResult({ status: final.status, output })
    } catch (cause) {
      showError(cause)
    } finally {
      setRunning(false)
    }
  }

  const color = result?.status === 'SUCCESS' ? 'success' : result?.status === 'PENDING' || result?.status === 'RUNNING' ? 'warning' : 'error'
  return (
    <Modal
      title={device ? `探测「${device.name}」（${device.deviceType ?? '?'}）` : '设备探测'}
      open={open}
      onCancel={onClose}
      footer={
        <Space>
          <Button onClick={onClose}>关闭</Button>
          <Button type="primary" loading={running} onClick={() => void run()}>发起探测</Button>
        </Space>
      }
      destroyOnHidden
    >
      <div style={{ display: 'flex', flexDirection: 'column', gap: 8 }}>
        <Typography.Text type="secondary" style={{ fontSize: 12 }}>
          探测命令从选定的机器发起（默认本机同步执行的设备；集群端点本身不是可登录的机器）。
        </Typography.Text>
        <Select
          style={{ width: 360 }}
          placeholder="选发起探测的机器"
          value={targetId}
          onChange={setTargetId}
          showSearch
          optionFilterProp="label"
          options={devices.map((row) => ({
            value: row.id,
            label: `${row.name}（${row.deviceType ?? '?'}${row.localExec ? ' · 本机同步' : ''}）`,
          }))}
        />
        {result ? (
          <div style={{ display: 'flex', flexDirection: 'column', gap: 4 }}>
            <Tag color={color}>{result.status === 'SUCCESS' ? '探测通过' : result.status === 'FAILED' || result.status === 'PARTIAL' ? '探测失败' : result.status}</Tag>
            {result.output ? <Typography.Paragraph><pre style={{ whiteSpace: 'pre-wrap', margin: 0 }}>{result.output}</pre></Typography.Paragraph> : null}
          </div>
        ) : null}
      </div>
    </Modal>
  )
}

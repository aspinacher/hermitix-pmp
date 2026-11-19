import { useState } from 'react'
import { Button, Modal, Spin, Typography } from 'antd'
import type { PluginPageProps } from '@hermitix-orbit/plugin-ui'
import { showError } from '@hermitix-orbit/plugin-ui'

/**
 * **「谁在用这个对象」的在用明细 + 删除闸**（S-234 P6/P7：池侧与设备侧共用）。
 *
 * <p>后端各有一个 usages 端点（`GET /ops/pools/{id}/usages`（P6 池侧）·
 * `GET /ops/nodes/{id}/usages`（P6 设备侧）），前端落法同制品页 P6（Artifacts.tsx）：
 * **有引用就把清单摆出来**（按引用方种类分组），**无引用才让用户确认删除**。</p>
 *
 * <p>单独成文件而非写进 OpsDevices：主文件已在 500 行 ratchet 基线上（600），只许降不许升
 * （S-210 规矩）——页面只接线，状态机（先查在用、再决定摆明细还是弹确认）收在本文件的
 * `useUsagesGuard`。</p>
 *
 * <p>**取不到就报错，不静默当空**：S-234 P6 的教训——明细被容错吞成空 ⇒
 * 界面显示「没人在用」却其实有，**静默的空清单比报错更坏**。故这里不用 `catch(() => [])`。</p>
 */

/** usages 端点的一行：引用方种类 + 名称。 */
export interface EntityUsage {
  kind: string
  name: string
}

/** 引用方种类 → 展示名（分组标题），由调用方给（池与设备的种类集不同）。 */
export type UsageKindLabels = Record<string, string>

/** 在用明细按引用方种类分组（保持后端返回次序）。 */
export interface UsageGroup {
  kind: string
  label: string
  names: string[]
}

export function groupUsages(rows: EntityUsage[], labels: UsageKindLabels): UsageGroup[] {
  const groups: UsageGroup[] = []
  for (const row of rows) {
    const found = groups.find((group) => group.kind === row.kind)
    if (found) {
      found.names.push(row.name)
    } else {
      groups.push({ kind: row.kind, label: labels[row.kind] ?? row.kind, names: [row.name] })
    }
  }
  return groups
}

/** 打开原因：inspect = 页签里点「在用」随便看；delete = 删除被引用拦下（文案点名「先解绑再删」）。 */
export type UsageReason = 'inspect' | 'delete'

/** 只要 id 与名字——对页面里的行结构化兼容，不引入反向依赖。 */
interface EntityRef {
  id: number
  name: string
}

export interface UsagesModalProps {
  entityName: string
  kindLabels: UsageKindLabels
  /** 「怎么解绑」的一句提示（池：换池入口在哪；设备：移出池/改部署目标）。 */
  unbindHint: string
  open: boolean
  loading: boolean
  usages: EntityUsage[]
  reason: UsageReason
  onClose: () => void
}

/** 在用明细弹窗：分组清单 + 两套文案（查看 / 删除被拦）。 */
export function UsagesModal({
  entityName, kindLabels, unbindHint, open, loading, usages, reason, onClose,
}: UsagesModalProps) {
  const groups = groupUsages(usages, kindLabels)
  return (
    <Modal
      title={reason === 'delete' ? `「${entityName}」正在被使用，不能删` : `「${entityName}」的在用情况`}
      open={open}
      onCancel={onClose}
      footer={<Button onClick={onClose}>知道了</Button>}
      destroyOnHidden
    >
      {reason === 'delete' ? (
        <Typography.Paragraph type="secondary" style={{ fontSize: 12 }}>
          这个对象还被下面这些对象引用着，<Typography.Text strong>先解除引用再删</Typography.Text>
          {unbindHint ? `（${unbindHint}）` : ''}，否则后端会拒绝删除。
        </Typography.Paragraph>
      ) : (
        <Typography.Paragraph type="secondary" style={{ fontSize: 12 }}>
          这个对象当前被谁引用。引用会保护它不被误删——删除前先在这里看清要解绑谁。
        </Typography.Paragraph>
      )}
      {loading ? (
        <div style={{ textAlign: 'center', padding: '24px 0' }}><Spin /></div>
      ) : groups.length === 0 ? (
        <Typography.Text type="secondary">无引用——当前没有任何对象引用它。</Typography.Text>
      ) : (
        <div style={{ display: 'flex', flexDirection: 'column', gap: 12 }}>
          {groups.map((group) => (
            <div key={group.kind}>
              <Typography.Text strong>{group.label}（{group.names.length}）</Typography.Text>
              <ul style={{ margin: '4px 0 0', paddingLeft: 20 }}>
                {group.names.map((name, index) => (
                  <li key={`${name}-${index}`}>{name}</li>
                ))}
              </ul>
            </div>
          ))}
        </div>
      )}
    </Modal>
  )
}

export interface UsagesGuardOptions {
  /** 对应后端的 usages 端点（池 / 设备各自一个）。**失败向外抛**（见文件头注释）。 */
  fetchUsages: (id: number) => Promise<EntityUsage[]>
  onDelete: (id: number) => void
  kindLabels: UsageKindLabels
  unbindHint: string
}

/**
 * 「在用 / 删除」联动（供操作列接线）。
 *
 * <p>把「先查在用、再决定弹不弹确认」的状态机收在一处：
 * <b>有引用 ⇒ 直接摆明细</b>（问了也删不掉，后端会 1005 拒）；
 * <b>无引用 ⇒ 才弹受控确认</b>（照制品页 P6 的受控 Popconfirm 落法）。</p>
 */
export function useUsagesGuard(http: PluginPageProps['http'], opts: UsagesGuardOptions) {
  const [target, setTarget] = useState<EntityRef | null>(null)
  const [rows, setRows] = useState<EntityUsage[]>([])
  const [loading, setLoading] = useState(false)
  const [reason, setReason] = useState<UsageReason>('inspect')
  // 受控 Popconfirm 的目标 id（null = 不弹）——先查在用才知道弹不弹
  const [confirmId, setConfirmId] = useState<number | null>(null)

  /** 打开「在用」明细；失败 showError（不静默当空）。 */
  async function inspect(row: EntityRef) {
    setTarget(row)
    setReason('inspect')
    setLoading(true)
    setRows([])
    try {
      setRows(await opts.fetchUsages(row.id))
    } catch (cause) {
      showError(cause)
    } finally {
      setLoading(false)
    }
  }

  /** 删除入口：先查在用，再决定摆明细还是弹确认。 */
  async function prepareDelete(row: EntityRef) {
    try {
      const found = await opts.fetchUsages(row.id)
      if (found.length > 0) {
        setRows(found)
        setTarget(row)
        setReason('delete')
      } else {
        setConfirmId(row.id)
      }
    } catch (cause) {
      showError(cause)
    }
  }

  /** 受控 Popconfirm 的 props（操作列按行展开）。 */
  function confirmProps(row: EntityRef) {
    return {
      open: confirmId === row.id,
      onConfirm: () => { setConfirmId(null); opts.onDelete(row.id) },
      onCancel: () => setConfirmId(null),
    }
  }

  const modal = (
    <UsagesModal
      entityName={target?.name ?? ''}
      kindLabels={opts.kindLabels}
      unbindHint={opts.unbindHint}
      open={target !== null}
      reason={reason}
      loading={loading}
      usages={rows}
      onClose={() => setTarget(null)}
    />
  )

  return { inspect, prepareDelete, confirmProps, modal }
}

import { Button, Popconfirm, Space, Tag, Typography } from 'antd'
import type { DataTableColumn } from '@hermitix-orbit/plugin-ui'

/**
 * **设备类型**（`ops_device_type`）——一台设备是什么、怎么接入。
 *
 * <p>从 {@code OpsDevices.tsx} 拆出（2026-11-09，按页签拆，S-210）：三个页签
 * （设备类型 / 设备 / 设备资源池）各自的列定义**自成一块**，混在一个文件里超行数上限。</p>
 */

/** 设备类型（`ops_device_type`）：一台设备是什么。 */
export interface DeviceType {
  id: number
  name: string
  /** 用途标识（PERF/MOCK/MIDDLEWARE…）——与 ops_pool.domains 同一套词表 */
  domain?: string
  /** 接入方式：LOCAL / SSH / AGENT / DOCKER / K8S…（**可自定义**，不限于内置那几种） */
  access?: string
  /** **是否本机同步执行**（S-227）：1/true = 平台本机起子进程同步跑；0/false = 走 agent 的 PULL 通道 */
  localExec?: number
  /** 接入参数模板（JSON：{字段名: 说明}） */
  paramSchema?: string
  /** 内置类型只作初值、不可删 */
  builtin?: number
  description?: string
}

/**
 * 这个设备类型是不是「本机同步执行」（S-227）。
 *
 * <p>判据＝**类型自己声明的 `local_exec`**，不是接入方式的名字——
 * 接入方式可自定义（MY_LOCAL / ANSIBLE / …），只有类型勾了「本机同步执行」才在本机起子进程。</p>
 */
export const isLocalExec = (row?: { localExec?: number | boolean } | null) => {
  const flag = row?.localExec
  if (flag === undefined || flag === null) {
    return false
  }
  if (typeof flag === 'boolean') {
    return flag
  }
  return flag === 1 || String(flag) === '1'
}

/** 接入参数模板 → 表单行（结构契约级：只解析 JSON 对象的键名，不做校验）。 */
export function paramFields(schema?: string): { name: string; hint: string }[] {
  if (!schema) {
    return []
  }
  try {
    const parsed = JSON.parse(schema) as Record<string, unknown>
    if (!parsed || typeof parsed !== 'object' || Array.isArray(parsed)) {
      return []
    }
    return Object.keys(parsed).map((name) => ({ name, hint: String(parsed[name] ?? '') }))
  } catch {
    return []
  }
}

/**
 * 设备类型的**列表列**。
 *
 * @param devices 全部设备（用来算「每个类型下有几台设备」）
 * @param canManage 是否有维护权限（决定「编辑 / 删除」列）
 * @param onEdit 编辑回调
 * @param onRemove 删除回调
 */
export function deviceTypeColumns(
  devices: { deviceType: string }[],
  canManage: boolean,
  onEdit: (row: DeviceType) => void,
  onRemove: (id: number) => void,
): DataTableColumn<DeviceType>[] {
  return [
    { title: '类型名', dataIndex: 'name', sortable: true, minWidth: 140 },
    { title: '用途标识', dataIndex: 'domain', width: 110, render: (v?: string) => v || '—' },
    {
      title: '接入方式', dataIndex: 'access', width: 110,
      render: (v: string | undefined, row: DeviceType) => (
        <Tag color={isLocalExec(row) ? 'blue' : 'green'}>{v || '—'}</Tag>
      ),
    },
    {
      title: '接入参数', key: 'params', width: 220,
      render: (_: unknown, row: DeviceType) => {
        const fields = paramFields(row.paramSchema)
        return fields.length
          ? <Space size={4} wrap>{fields.map((f) => <Tag key={f.name}>{f.name}</Tag>)}</Space>
          : <Typography.Text type="secondary">无</Typography.Text>
      },
    },
    {
      title: '设备数', key: 'count', width: 90,
      render: (_: unknown, row: DeviceType) => devices.filter((d) => d.deviceType === row.name).length,
    },
    {
      title: '来源', dataIndex: 'builtin', width: 90,
      render: (v?: number) => (v === 1 ? <Tag color="gold">内置</Tag> : <Tag>自定义</Tag>),
    },
    { title: '说明', dataIndex: 'description', render: (v?: string) => v || '—' },
    ...(canManage ? [{
      title: '操作', key: 'actions', width: 130, fixed: 'right' as const, alwaysShow: true, resizable: false,
      render: (_: unknown, row: DeviceType) => {
        const used = devices.filter((d) => d.deviceType === row.name).length
        return (
          <Space size={4}>
            <Button type="link" onClick={() => onEdit(row)}>编辑</Button>
            {row.builtin === 1
              ? <Typography.Text type="secondary" style={{ fontSize: 12 }}>内置不可删</Typography.Text>
              : <Popconfirm
                  title={used > 0 ? `还有 ${used} 台设备挂在该类型下，先改掉它们再删` : '删除该类型？'}
                  okButtonProps={{ disabled: used > 0 }}
                  onConfirm={() => onRemove(row.id)}
                >
                  <Button type="link" danger>删除</Button>
                </Popconfirm>}
          </Space>
        )
      },
    }] : []),
  ]
}

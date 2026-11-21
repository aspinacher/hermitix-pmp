import { useCallback, useEffect, useState } from 'react'
import { Button, Divider, Input, Popconfirm, Space, Table, Typography, message } from 'antd'
import { DeleteOutlined } from '@ant-design/icons'
import { showError } from '@hermitix-orbit/plugin-ui'
import type { PluginPageProps } from '@hermitix-orbit/plugin-ui'
/**
 * 场景**环境变量**（`/scenarios/{id}/env`）：压测时**注入执行机进程 env**——引擎无关的**通用块**。
 *
 * <p>此前这组接口（GET/POST/DELETE）只有后端、**没有任何 UI**——而执行机领取任务时确实带着它
 * （`ExecutionClaim` 把 `env` 随材料下发），等于一个配不了却会生效的洞（S-192 补缺）。</p>
 *
 * <p>后端是**按名 upsert**（同名覆盖），故这里不做批量保存：添加即落库、删除即删，列表随时刷新。</p>
 */
export default function ScenarioEnvVars({ http, scenarioId, canManage }: {
  http: PluginPageProps['http']
  scenarioId: number
  canManage: boolean
}) {
  interface EnvVar { id: number; envKey: string; envValue?: string }
  const [rows, setRows] = useState<EnvVar[]>([])
  const [key, setKey] = useState('')
  const [value, setValue] = useState('')
  const [saving, setSaving] = useState(false)

  const load = useCallback(async () => {
    setRows((await http.get<EnvVar[]>(`/api/v1/scenarios/${scenarioId}/env`).catch(() => [])) ?? [])
  }, [http, scenarioId])
  useEffect(() => { void load() }, [load])

  async function add() {
    const name = key.trim()
    if (!name) {
      message.warning('请填变量名')
      return
    }
    setSaving(true)
    try {
      await http.post(`/api/v1/scenarios/${scenarioId}/env`, { envKey: name, envValue: value })
      setKey('')
      setValue('')
      await load()
    } catch (cause) {
      showError(cause)
    } finally {
      setSaving(false)
    }
  }
  async function remove(row: EnvVar) {
    try {
      await http.del(`/api/v1/scenarios/${scenarioId}/env/${row.id}`)
      await load()
    } catch (cause) {
      showError(cause)
    }
  }

  return (
    <Space orientation="vertical" size={6} style={{ display: 'flex' }}>
      <Divider style={{ margin: '4px 0' }}>环境变量（注入执行机进程 env，引擎无关）</Divider>
      {rows.length === 0 ? (
        <Typography.Text type="secondary">暂无环境变量</Typography.Text>
      ) : (
        <Table
          rowKey="id" size="small" pagination={false} dataSource={rows}
          columns={[
            {
              title: '变量名', dataIndex: 'envKey', width: 240,
              render: (v: string) => <Typography.Text code>{v}</Typography.Text>,
            },
            { title: '值', dataIndex: 'envValue', ellipsis: true, render: (v?: string) => v || '—' },
            {
              title: '操作', key: 'actions', width: 80,
              render: (_: unknown, row: EnvVar) => (canManage && (
                <Popconfirm title={`删除环境变量 ${row.envKey}？`} onConfirm={() => void remove(row)}>
                  <Button type="link" danger icon={<DeleteOutlined />} />
                </Popconfirm>
              )),
            },
          ]}
        />
      )}
      {canManage && (
        <Space.Compact style={{ width: '100%' }}>
          <Input style={{ width: 240 }} placeholder="变量名（字母 / 数字 / 下划线）" value={key}
            onChange={(event) => setKey(event.target.value)} />
          <Input placeholder="值" value={value}
            onChange={(event) => setValue(event.target.value)} onPressEnter={() => void add()} />
          <Button type="primary" loading={saving} onClick={() => void add()}>添加 / 覆盖</Button>
        </Space.Compact>
      )}
      <Typography.Text type="secondary" style={{ fontSize: 12 }}>
        变量名会被校验（字母 / 数字 / 下划线，不以数字开头）；同名即覆盖。压测时随任务下发到执行机进程。
      </Typography.Text>
    </Space>
  )
}

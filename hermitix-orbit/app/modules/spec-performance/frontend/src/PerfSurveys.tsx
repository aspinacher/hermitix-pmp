import { useEffect, useState } from 'react'
import { Button, Card, Empty, Input, message, Popconfirm, Space, Table, Tag, Typography } from 'antd'
import { PlusOutlined, SearchOutlined } from '@ant-design/icons'
import { DataTable } from '@hermitix-orbit/plugin-ui'
import type { PageData, PluginPageProps } from '@hermitix-orbit/plugin-ui'

/** 性能调研列表页（S-109，27 册 §5.1）：项目内调研表清单 + 新建（空白）/ 检索 / 删除；
 *  编辑走 /perf/surveys/:id（问卷式整页，余片）。 */
interface SurveyRow {
  id: number
  name: string
  targetSystem?: string
  status: string
  origin: string
  updateTime?: string
}

export default function PerfSurveys({ http, hasPermission, navigate }: PluginPageProps) {
  const [rows, setRows] = useState<SurveyRow[]>([])
  const [loading, setLoading] = useState(false)
  const [search, setSearch] = useState('')
  const canManage = hasPermission !== undefined ? hasPermission('scenario:manage') : true

  const load = async () => {
    setLoading(true)
    try {
      const data = await http.get<{ list?: SurveyRow[] }>('/api/v1/surveys')
      setRows((data as unknown as { list?: SurveyRow[] }).list ?? [])
    } finally {
      setLoading(false)
    }
  }

  useEffect(() => { void load() }, [])

  const create = async () => {
    try {
      const created = await http.post<{ surveyId?: number }>('/api/v1/surveys', {})
      const id = (created as unknown as { surveyId?: number }).surveyId
      if (id) {
        navigate(`/perf/surveys/${id}`)
      } else {
        await load()
      }
    } catch (e) {
      message.error('新建失败')
    }
  }

  const remove = async (id: number) => {
    try {
      await http.del(`/api/v1/surveys/${id}`)
      message.success('已删除')
      await load()
    } catch (e) {
      message.error('删除失败')
    }
  }

  const shown = rows.filter((r) => !search || (r.name ?? '').includes(search) || (r.targetSystem ?? '').includes(search))

  return (
    <Card title={
      <Space>
        <Typography.Text strong>性能调研</Typography.Text>
        {canManage && <Button type="primary" icon={<PlusOutlined />} onClick={() => void create()}>新建调研表</Button>}
      </Space>
    } extra={
      <Input allowClear prefix={<SearchOutlined />} placeholder="按名称 / 被测系统检索" style={{ width: 240 }}
        value={search} onChange={(e) => setSearch(e.target.value)} />
    }>
      {shown.length === 0 && !loading ? (
        <Empty description="还没有调研表——点「新建调研表」开始（从空白新建；从文档生成初稿随余片）" />
      ) : (
        <DataTable<SurveyRow>
          tableKey="perf.survey.list"
          loading={loading}
          dataSource={shown}
          columns={[
            { title: '调研表', dataIndex: 'name' },
            { title: '被测系统', dataIndex: 'targetSystem', render: (v) => v || '—' },
            { title: '状态', dataIndex: 'status', render: (v: string) => (v === 'CONFIRMED' ? <Tag color="green">定稿</Tag> : <Tag>草稿</Tag>) },
            { title: '来源', dataIndex: 'origin', render: (v: string) => (v === 'DOC' ? '文档解析' : v === 'MIX' ? '混合' : '人工填写') },
            { title: '更新时间', dataIndex: 'updateTime' },
            { title: '操作', render: (_, r) => (
              <Space>
                <Button size="small" type="link" onClick={() => navigate(`/perf/surveys/${r.id}`)}>打开</Button>
                {canManage && (
                  <Popconfirm title="确认删除该调研表？" onConfirm={() => void remove(r.id)}>
                    <Button size="small" type="link" danger>删除</Button>
                  </Popconfirm>
                )}
              </Space>
            ) },
          ]}
          pagination={{ pageSize: 20 }}
        />
      )}
    </Card>
  )
}

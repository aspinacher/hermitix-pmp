import { useCallback, useEffect, useState } from 'react'
import { Button, Card, Form, Input, Modal, Select, Space, Tag, Typography, message } from 'antd'
import { DataTable, MarkdownEditor, OptionDictEditor, useOptions, PageTitle, showError } from '@hermitix-orbit/plugin-ui'
import type { DataTableColumn } from '@hermitix-orbit/plugin-ui'
import type { PageData, PluginPageProps } from '@hermitix-orbit/plugin-ui'

/**
 * 用例列表。
 *
 * <p>`GET/POST /api/v1/cases`（查看需 `case:view`，新建需 `case:create`）。列表支持按模块、类型与关键词过滤；
 * 「新建」按钮按 `case:create` 显隐——前端过滤只是体验，真正的拦截在后端路由。</p>
 */
export interface TestCase {
  id: number
  name: string
  description?: string
  module?: string
  tags?: string[]
  /** 用例类型：API_TEST / UI_TEST / PERFORMANCE 等 */
  caseType?: string
  creator?: string
  createTime?: string
  updateTime?: string
  version?: number
}

/** 用例类型**内置默认**（可在「用例类型选项」字典 `testcase.caseType.options` 里自定义 / 增删）。 */
const DEFAULT_CASE_TYPES = 'API_TEST:接口测试,UI_TEST:UI 测试,PERFORMANCE:性能测试'

export default function CaseList({ http, hasPermission, navigate, user, isAdmin }: PluginPageProps) {
  const [rows, setRows] = useState<TestCase[]>([])
  const [total, setTotal] = useState(0)
  const [pageNum, setPageNum] = useState(1)
  const [pageSize, setPageSize] = useState(20)
  const [keyword, setKeyword] = useState('')
  const [loading, setLoading] = useState(false)
  const [creating, setCreating] = useState(false)
  const [form] = Form.useForm()

  const canCreate = hasPermission('case:create')
  // 用例类型选项：可在「用例类型选项」字典里自定义（管理员可在本页就地编辑）
  const { options: caseTypes, reload: reloadCaseTypes } = useOptions(http, 'testcase.caseType.options', DEFAULT_CASE_TYPES)

  const load = useCallback(async () => {
    setLoading(true)
    try {
      const data = await http.get<PageData<TestCase>>('/api/v1/cases', {
        pageNum,
        pageSize,
        keyword: keyword || undefined,
      })
      setRows(data.list ?? [])
      setTotal(data.total ?? 0)
    } finally {
      setLoading(false)
    }
  }, [http, pageNum, pageSize, keyword])

  useEffect(() => {
    void load()
  }, [load])

  async function create(values: Partial<TestCase>) {
    try {
      await http.post('/api/v1/cases', values)
      message.success('用例已创建')
      setCreating(false)
      form.resetFields()
      setPageNum(1)
      await load()
    } catch (cause) {
      showError(cause)
    }
  }

  const columns: DataTableColumn<TestCase>[] = [
    {
      title: '用例名称',
      dataIndex: 'name', sortable: true,
      render: (name: string, row) => (
        <Space orientation="vertical" size={0}>
          <Typography.Link onClick={() => navigate(`/cases/${row.id}`)}>{name}</Typography.Link>
          {row.description ? (
            <Typography.Text type="secondary" style={{ fontSize: 12 }} ellipsis>
              {row.description}
            </Typography.Text>
          ) : null}
        </Space>
      ),
    },
    { title: '模块', dataIndex: 'module', sortable: true, width: 140, render: (value?: string) => value ?? '—' },
    {
      title: '类型',
      dataIndex: 'caseType', sortable: true,
      width: 120,
      render: (value?: string) => (value ? <Tag>{caseTypes.find((t) => t.value === value)?.label ?? value}</Tag> : '—'),
    },
    {
      title: '标签',
      dataIndex: 'tags', sortable: true,
      width: 200,
      render: (tags?: string[]) =>
        tags && tags.length > 0 ? (
          <Space size={4} wrap>
            {tags.map((tag) => (
              <Tag key={tag} color="blue">
                {tag}
              </Tag>
            ))}
          </Space>
        ) : (
          '—'
        ),
    },
    { title: '版本', dataIndex: 'version', sortable: true, width: 80, render: (value?: number) => (value === undefined ? '—' : `v${value}`) },
    { title: '创建人', dataIndex: 'creator', sortable: true, width: 120, render: (value?: string) => value ?? '—' },
    { title: '更新时间', dataIndex: 'updateTime', sortable: true, width: 180, render: (value?: string) => value ?? '—' },
    {
      title: '操作',
      key: 'actions',
      width: 90,
      render: (_, row) => (
        <Button type="link" onClick={() => navigate(`/cases/${row.id}`)}>
          详情
        </Button>
      ),
    },
  ]

  return (
    <Card
      title={<PageTitle text="用例列表" topic="case.list" />}
      extra={
        <Space>
          <Input.Search
            placeholder="按名称 / 描述搜索"
            allowClear
            style={{ width: 240 }}
            onSearch={(value) => {
              setPageNum(1)
              setKeyword(value.trim())
            }}
          />
          {canCreate && (
            <Button type="primary" onClick={() => setCreating(true)}>
              新建用例
            </Button>
          )}
          {isAdmin && (
            <OptionDictEditor http={http} configKey="testcase.caseType.options" fallback={DEFAULT_CASE_TYPES}
              label="用例类型选项" onSaved={reloadCaseTypes} />
          )}
        </Space>
      }
    >
      <DataTable tableKey="testcase.cases" user={user}
        rowKey="id"
        columns={columns}
        dataSource={rows}
        loading={loading}
        pagination={{
          current: pageNum,
          pageSize,
          total,
          showSizeChanger: true,
          showTotal: (count) => `共 ${count} 条`,
          onChange: (page, size) => {
            setPageNum(page)
            setPageSize(size)
          },
        }}
      />

      <Modal
        title="新建用例"
        open={creating}
        onCancel={() => setCreating(false)}
        onOk={() => form.submit()}
        width={820}
        destroyOnHidden
      >
        <Form form={form} layout="vertical" onFinish={create}>
          <Form.Item name="name" label="用例名称" rules={[{ required: true, message: '请输入用例名称' }]}>
            <Input id="name" placeholder="如：用户登录测试" />
          </Form.Item>
          <Form.Item name="module" label="所属模块">
            <Input id="module" placeholder="如：用户中心" />
          </Form.Item>
          <Form.Item name="caseType" label="用例类型" initialValue="API_TEST">
            <Select id="workType" options={caseTypes} />
          </Form.Item>
          <Form.Item name="description" label="描述" getValueFromEvent={(value: string) => value}>
            <MarkdownEditor />
          </Form.Item>
        </Form>
      </Modal>
    </Card>
  )
}

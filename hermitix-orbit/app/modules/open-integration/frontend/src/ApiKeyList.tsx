import { useCallback, useEffect, useState } from 'react'
import { Button, Card, Form, Input, Modal, Popconfirm, Space, Tag, Tooltip, Typography, message } from 'antd'
import { PlusOutlined } from '@ant-design/icons'
import { DataTable, PageTitle, showError } from '@hermitix-orbit/plugin-ui'
import type { DataTableColumn } from '@hermitix-orbit/plugin-ui'
import type { PluginPageProps } from '@hermitix-orbit/plugin-ui'
import { LoadErrorAlert, SecretRevealModal } from './common'
import { deleteWithBody } from './openHttp'
import { statusMeta, type ApiKey, type ApiKeyIssued } from './types'

/**
 * API 客户端（开放集成域 M05，路由 `open.clients`）。
 *
 * <p><b>接口面</b>：{@code GET/POST /api/v1/open/api-keys}、
 * {@code DELETE /api/v1/open/api-keys/{id}}（body {@code {rotate:true}} = 轮换）。</p>
 *
 * <p><b>明文密钥只显一次</b>：后端只在签发（POST）与轮换（DELETE + rotate）的那一次响应里
 * 返回明文 secret，列表一律给掩码。因此本页把明文放在**独立弹窗**里、用户确认后即从内存丢弃，
 * 页面状态里不留明文副本——这是「密钥丢了只能重签」这一约束下唯一诚实的做法。</p>
 *
 * <p><b>吊销与轮换都是行内直达按钮</b>（不藏进「更多」菜单）：密钥泄漏是需要**立刻**处置的事，
 * 多一层菜单就多一次犹豫。两者都带二次确认——吊销不可恢复，轮换会让旧键立即失效。</p>
 */
export default function ApiKeyList({ http, hasPermission, user }: PluginPageProps) {
  const canManage = hasPermission('open:api-key:manage')
  const [rows, setRows] = useState<ApiKey[]>([])
  const [loading, setLoading] = useState(false)
  /** 列表拉取失败：页面内留一块可重试的错误说明（不只靠一闪而过的全局提示） */
  const [loadError, setLoadError] = useState<unknown>(null)
  const [creating, setCreating] = useState(false)
  const [saving, setSaving] = useState(false)
  /** 正在吊销/轮换的密钥 id（行内按钮的 loading 态）；id 是 ULID 字符串 */
  const [actingId, setActingId] = useState<string | null>(null)
  /** 明文密钥：只在弹窗打开期间存在于内存，关闭即清空 */
  const [revealed, setRevealed] = useState<{ secret: string; title: string; extra?: string } | null>(null)
  const [form] = Form.useForm<{ name: string; scopes?: string }>()

  const load = useCallback(async () => {
    setLoading(true)
    setLoadError(null)
    try {
      // 列表回包两种形状都认（裸数组 / {list:[...]}）——契约给的是数组，但后端若改成
      // 分页对象也不至于白屏（与 notification 的列表页同一写法）。
      const data = await http.get<ApiKey[] | { list?: ApiKey[] }>('/api/v1/open/api-keys')
      setRows(Array.isArray(data) ? data : (data?.list ?? []))
    } catch (cause) {
      setLoadError(cause)
    } finally {
      setLoading(false)
    }
  }, [http])

  useEffect(() => {
    void load()
  }, [load])

  /**
   * 轮换：服务端在一次调用里「签发新键 + 把旧键置废弃」，并把**新键的明文**一并返回
   * （明文只此一次，取不到就等于白签）。
   *
   * <p>用带 body 的 DELETE 而非 {@code http.del}：共享契约的 {@code del(url)} 没有 body 位，
   * 而「轮换」这个动作必须靠 body 里的 {@code rotate:true} 表达（详见 {@link deleteWithBody}）。</p>
   */
  async function rotate(key: ApiKey) {
    setActingId(key.id)
    try {
      const issued = await deleteWithBody<ApiKeyIssued & { newKey?: ApiKeyIssued }>(
        `/api/v1/open/api-keys/${key.id}`,
        { rotate: true },
      )
      // 兼容两种回包形状：新键平铺在顶层，或包在 newKey 里
      const fresh = issued?.secret ? issued : issued?.newKey
      if (fresh?.secret) {
        setRevealed({
          secret: fresh.secret,
          title: '轮换完成：新密钥已签发',
          extra: `旧密钥「${key.name}」已置废弃，此后调用平台接口须改用新密钥。`,
        })
      } else {
        message.success(`已轮换「${key.name}」：新密钥已签发（旧密钥已置废弃）`)
      }
      await load()
    } catch (cause) {
      showError(cause)
    } finally {
      setActingId(null)
    }
  }

  /** 吊销：不可恢复，带二次确认。 */
  async function revoke(key: ApiKey) {
    setActingId(key.id)
    try {
      await http.del(`/api/v1/open/api-keys/${key.id}`)
      message.success(`已吊销「${key.name}」`)
      await load()
    } catch (cause) {
      showError(cause)
    } finally {
      setActingId(null)
    }
  }

  async function submit(values: { name: string; scopes?: string }) {
    setSaving(true)
    try {
      const body: Record<string, unknown> = { name: values.name.trim() }
      // scopes 只在用户填了才带（可选字段；后端未实现时也不该因此报错）
      const scopes = (values.scopes ?? '').trim()
      if (scopes) {
        body.scopes = scopes
      }
      const issued = await http.post<ApiKeyIssued>('/api/v1/open/api-keys', body)
      setCreating(false)
      form.resetFields()
      if (issued?.secret) {
        setRevealed({
          secret: issued.secret,
          title: '密钥已签发',
          extra: '请立刻复制并妥善保存——关闭后平台不再保存明文，也无法再次查看。',
        })
      } else {
        message.success('密钥已签发')
      }
      await load()
    } catch (cause) {
      showError(cause)
    } finally {
      setSaving(false)
    }
  }

  const columns: DataTableColumn<ApiKey>[] = [
    { title: '名称', dataIndex: 'name', sortable: true, minWidth: 160 },
    {
      title: '状态',
      dataIndex: 'status',
      sortable: true,
      width: 110,
      render: (status?: string) => {
        const meta = statusMeta(status)
        return <Tag color={meta.color}>{meta.label}</Tag>
      },
    },
    {
      title: '密钥',
      dataIndex: 'maskedSecret',
      width: 240,
      ellipsis: { showTitle: false },
      render: (masked?: string) =>
        masked ? (
          <Tooltip title={masked}>
            <Typography.Text code style={{ fontSize: 12 }}>{masked}</Typography.Text>
          </Tooltip>
        ) : (
          <Typography.Text type="secondary">—</Typography.Text>
        ),
    },
    {
      title: '最近调用',
      dataIndex: 'lastUsedAt',
      sortable: true,
      width: 180,
      render: (lastUsedAt?: string | null) =>
        lastUsedAt ? (
          <Typography.Text>{lastUsedAt}</Typography.Text>
        ) : (
          <Typography.Text type="secondary">从未调用</Typography.Text>
        ),
    },
    { title: '创建时间', dataIndex: 'createTime', sortable: true, width: 180 },
    ...(canManage
      ? [
          {
            title: '操作',
            key: 'actions',
            width: 170,
            resizable: false,
            render: (_: unknown, key: ApiKey) => (
              <Space size={4}>
                <Popconfirm
                  title="轮换该密钥？"
                  description="将签发一把新密钥并把本密钥置为废弃——此后用它调用平台接口会失败。"
                  okText="轮换"
                  cancelText="取消"
                  onConfirm={() => void rotate(key)}
                >
                  <Button type="link" size="small" loading={actingId === key.id}>
                    轮换
                  </Button>
                </Popconfirm>
                <Popconfirm
                  title="吊销该密钥？"
                  description="吊销后立即失效且不可恢复，持有者须换新密钥。"
                  okText="吊销"
                  okType="danger"
                  cancelText="取消"
                  onConfirm={() => void revoke(key)}
                >
                  <Button type="link" size="small" danger loading={actingId === key.id}>
                    吊销
                  </Button>
                </Popconfirm>
              </Space>
            ),
          },
        ]
      : []),
  ]

  return (
    <Card
      title={<PageTitle text="API 客户端" topic="open.clients" />}
      extra={
        canManage && (
          <Button type="primary" icon={<PlusOutlined />} onClick={() => setCreating(true)}>
            签发密钥
          </Button>
        )
      }
    >
      <Typography.Paragraph type="secondary" style={{ marginTop: 0 }}>
        外部系统凭 API 密钥调用平台开放接口。密钥明文只在签发 / 轮换的那一次展示，之后一律以掩码显示；
        密钥疑似泄漏请直接吊销。
      </Typography.Paragraph>

      {loadError ? (
        <LoadErrorAlert error={loadError} onRetry={() => void load()} what="API 客户端列表" />
      ) : (
        <DataTable<ApiKey>
          tableKey="open.apiKeys"
          user={user}
          rowKey="id"
          columns={columns}
          dataSource={rows}
          loading={loading}
          search={{
            placeholder: '搜索密钥名称',
            localFields: ['name'],
          }}
          locale={{
            emptyText: (
              <div style={{ padding: '24px 0' }}>
                <Typography.Text type="secondary">
                  还没有 API 客户端——点右上角「签发密钥」创建第一把。
                </Typography.Text>
              </div>
            ),
          }}
          pagination={{
            pageSize: 20,
            showSizeChanger: true,
            showTotal: (count) => `共 ${count} 条`,
          }}
        />
      )}

      <Modal
        title="签发 API 密钥"
        open={creating}
        onCancel={() => setCreating(false)}
        onOk={() => form.submit()}
        confirmLoading={saving}
        okText="签发"
        cancelText="取消"
        destroyOnHidden
      >
        <Form form={form} layout="vertical" onFinish={submit}>
          <Form.Item
            name="name"
            label="名称"
            extra="用于辨认这把密钥的用途，名称唯一（如：性能平台对接）。"
            rules={[{ required: true, message: '请输入密钥名称' }]}
          >
            <Input id="name" placeholder="如：压测平台对接" maxLength={64} />
          </Form.Item>
          <Form.Item
            name="scopes"
            label="权限范围（可选）"
            extra="空格分隔的权限标识（与登录方式预设的 scope 同一写法）；留空表示不额外限制。"
          >
            <Input id="scopes" placeholder="如：open:api-key:manage projects:read" />
          </Form.Item>
        </Form>
      </Modal>

      {revealed && (
        <SecretRevealModal
          open
          secret={revealed.secret}
          title={revealed.title}
          extra={
            revealed.extra ? (
              <Typography.Paragraph type="secondary" style={{ fontSize: 12 }}>
                {revealed.extra}
              </Typography.Paragraph>
            ) : undefined
          }
          onClose={() => setRevealed(null)}
        />
      )}
    </Card>
  )
}

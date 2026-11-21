import {
  Button, Drawer, Form, Input, Modal, Popconfirm, Select, Space, Table, Tag, Typography,
} from 'antd'
import { PlusOutlined, ReloadOutlined } from '@ant-design/icons'
import { DEPLOY_FORMS } from './MockInstanceForm'
import type { EnvPool, OpsNode } from './MockInstanceForm'

/**
 * **部署环境池**的抽屉与表单（S-191 从工作台搬进 IDE · S-221 抽出成独立组件）。
 *
 * <p>池＝一组可供挡板部署的机器（成员须为**独立环境**，平台本机不可作挡板环境）。
 * 池的部署形态决定部署命令（容器 docker run / 虚拟机进程式）。</p>
 *
 * <p><b>为什么单独一个组件</b>：{@code MockScriptIde.tsx} 已 1200+ 行（S-210 的 500 行门禁
 * 是**结构债**，本项不背锅但也不让它更糟）——环境池是低频配置、自成一块，抽出后两边都好读。</p>
 */

export default function MockEnvPoolDrawer({
  open, onClose, onCancelForm, canManage, pools, nodes, form, editing, modalOpen, saving,
  onReload, onCreate, onEdit, onRemove, onSubmit,
}: {
  /** 抽屉是否打开。 */
  open: boolean
  /** 关闭抽屉。 */
  onClose: () => void
  /** 关闭表单弹窗。 */
  onCancelForm: () => void
  /** 有管理权限（新建 / 编辑 / 删除）。 */
  canManage: boolean
  /** 环境池清单。 */
  pools: EnvPool[]
  /** 机器清单（选成员用）。 */
  nodes: OpsNode[]
  /** 表单实例（由父组件持有，父组件负责提交逻辑）。 */
  form: ReturnType<typeof Form.useForm>[0]
  /** 正在编辑的池（null = 新建）。 */
  editing: EnvPool | null
  /** 表单弹窗是否打开。 */
  modalOpen: boolean
  /** 保存中。 */
  saving: boolean
  /** 刷新清单。 */
  onReload: () => void
  /** 新建。 */
  onCreate: () => void
  /** 编辑。 */
  onEdit: (pool: EnvPool) => void
  /** 删除。 */
  onRemove: (pool: EnvPool) => void
  /** 提交表单。 */
  onSubmit: (values: Record<string, unknown>) => void
}) {
  return (
    <>
      <Drawer title="部署环境池" width={860} open={open} onClose={onClose}>
        <Typography.Paragraph type="secondary" style={{ fontSize: 12 }}>
          挡板部署目标从环境池分配：池＝一组可供挡板部署的机器（成员须为**独立环境**，平台本机不可作挡板环境）。
          池的部署形态决定部署命令（容器 docker run / 虚拟机进程式）。挡板实例是「关联系统」替身，必须活在 SUT 可达的独立环境里。
        </Typography.Paragraph>
        <Space style={{ marginBottom: 8 }}>
          <Button size="small" icon={<ReloadOutlined />} onClick={onReload}>刷新</Button>
          {canManage && (
            <Button size="small" type="primary" icon={<PlusOutlined />} onClick={onCreate}>新建环境池</Button>
          )}
        </Space>
        <Table
          rowKey="id" size="small" dataSource={pools} pagination={false}
          columns={[
            { title: '池名', dataIndex: 'name' },
            {
              title: '部署形态', dataIndex: 'form', width: 110,
              render: (value: string) => (
                <Tag color={value === 'VM' ? 'purple' : 'geekblue'}>{value === 'VM' ? '虚拟机' : '容器'}</Tag>
              ),
            },
            {
              title: '成员机器', key: 'members',
              render: (_: unknown, row: EnvPool) => (row.nodeIds?.length
                ? <Space size={4} wrap>
                    {row.nodeIds.map((id) => <Tag key={id}>{nodes.find((n) => n.id === id)?.name ?? `#${id}`}</Tag>)}
                  </Space>
                : <Typography.Text type="secondary">空池（部署前请加成员机器）</Typography.Text>),
            },
            { title: '说明', dataIndex: 'description', render: (value?: string) => value || '—' },
            ...(canManage ? [{
              title: '操作', key: 'actions', width: 130,
              render: (_: unknown, row: EnvPool) => (
                <Space size={4}>
                  <Button type="link" onClick={() => onEdit(row)}>编辑</Button>
                  <Popconfirm title="删除该环境池？（已引用它的实例会留下悬空的 poolId）"
                    onConfirm={() => onRemove(row)}>
                    <Button type="link" danger>删除</Button>
                  </Popconfirm>
                </Space>
              ),
            }] : []),
          ]}
        />
      </Drawer>

      {/* 环境池 新建 / 编辑 */}
      <Modal
        title={editing ? `编辑环境池：${editing.name}` : '新建部署环境池'}
        open={modalOpen} onCancel={onCancelForm} confirmLoading={saving}
        okText="保存" okButtonProps={{ disabled: !canManage }}
        onOk={() => form.submit()} destroyOnHidden
      >
        <Form form={form} layout="vertical"
          onFinish={(values) => onSubmit(values as Record<string, unknown>)}>
          <Form.Item name="name" label="池名" rules={[{ required: true, message: '请输入池名' }]}>
            <Input id="pool-name" placeholder="如 容器环境池" />
          </Form.Item>
          <Form.Item name="form" label="部署形态" initialValue="CONTAINER">
            <Select id="pool-form" options={DEPLOY_FORMS} />
          </Form.Item>
          <Form.Item name="nodeIds" label="成员机器（仅独立环境；用容器可模拟虚拟机）">
            <Select id="pool-nodes" mode="multiple" allowClear placeholder="选机器"
              options={nodes.filter((node) => node.access !== 'LOCAL').map((node) => ({
                value: node.id,
                label: `${node.name}（${node.deviceType ?? '设备'}${node.status ? ' · ' + node.status : ''}）`,
              }))} />
          </Form.Item>
          <Form.Item name="description" label="说明">
            <Input.TextArea rows={2} placeholder="这组环境给哪类挡板用" />
          </Form.Item>
        </Form>
      </Modal>
    </>
  )
}

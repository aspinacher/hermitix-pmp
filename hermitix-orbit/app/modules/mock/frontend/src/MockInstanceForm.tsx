import { useEffect, useMemo, useState } from 'react'
import { Form, Input, InputNumber, Select, Switch, Space } from 'antd'
import { MarkdownEditor } from '@hermitix-orbit/plugin-ui'
import type { PluginPageProps } from '@hermitix-orbit/plugin-ui'
import { parseSpec } from './mockOps'
import { mockRuntimes } from './mockRuntimes'
import type { MockRuntime } from './mockRuntimes'

/**
 * 挡板实例的**表单 + 依赖数据**（S-178 抽出；S-191 起 `/mock` 工作台并入 IDE，只剩 IDE 一个使用者）。
 *
 * <p>为什么抽：实例的增删改原来只在「挡板工具」页有，用户要求「配置也集成到 ide 的界面，
 * 最好全部移到 ide」。**照抄一份表单**是最省事的做法，也必然 drift —— 那份表单里有
 * 三条互相咬合的规则（外部登记豁免机器必填 / 选池后机器只能是池成员 / 选池后形态跟池变），
 * 抄两份就有两处要同步。故抽成共用组件：一份实现、两处入口。</p>
 *
 * <p>三条规则（都在 S-94 / S-97 定过，别在副本里改口径）：</p>
 * <ol>
 *   <li>**平台管理的实例必须指定部署机器**，且只能选 **REMOTE**（禁平台本机——挡板是关联系统
 *       替身，须活在被测系统可达的独立环境；起在平台本机等于让 SUT 依赖平台自身）；</li>
 *   <li>**外部登记豁免**（只登记一个已有挡板的地址，平台不部署）；</li>
 *   <li>**挂了环境池，机器只能是池成员**、部署形态默认取池的形态（池**治理**部署目标，不只是标签）。</li>
 * </ol>
 *
 * <p>组件只管「表单 + 选项数据」，**不碰保存**：保存由调用方做（工作台与 IDE 的保存后
 * 动作不同——工作台刷新列表，IDE 还要重载交易）。</p>
 */
export interface MockInstanceRow {
  id: number; name: string; systemCode?: string; projectId?: number
  nodeId?: number; httpPort: number; workDir?: string; deployArtifactId?: number
  deployForm?: string; poolId?: number
  external: number; status: string; description?: string; updateTime?: string
}

/** 运维中心的机器（`GET /ops/nodes`）。S-189 起设备类型数据化：用 `access` 判是否平台本机（LOCAL）。 */
export interface OpsNode { id: number; name: string; deviceType?: string; access?: string; status?: string }
// S-309 R5：节点 = Machine 资源（spec JSON 串）——access 由 spec.localExec 映射，解析器复用 mockOps.parseSpec
/** 挡板部署环境池（S-94）。 */
export interface EnvPool { id: number; name: string; form: string; description?: string; nodeIds?: number[] }

/**
 * 制品库里的一条（`GET /api/v1/artifacts`）——只取运行时选择器要用的几个字段。
 *
 * <p>用「列表」口而不是「按 id」口：列表口**不下发存储键与令牌**（那是内部信息），
 * 正合适给下拉用。</p>
 */
export interface ArtifactLite {
  id: number; name: string; version?: string; category: string; filename: string
}

export const DEPLOY_FORMS = [
  { value: 'CONTAINER', label: '容器部署（docker run）' },
  { value: 'VM', label: '虚拟机部署（进程式）' },
]

export interface MockInstanceFormProps {
  http: PluginPageProps['http']
  /** 受控 Form 实例由调用方持有（调用方要 form.submit() / resetFields()） */
  form: ReturnType<typeof Form.useForm>[0]
  /** 编辑中的实例；null = 新建 */
  editing: MockInstanceRow | null
  /** 校验通过后的提交。**不传＝表单只做输入与校验，保存由调用方自己触发** */
  onSubmit?: (values: Record<string, unknown>) => void | Promise<void>
  /**
   * **只显示第几步**（S-234 P7 的「新建挡板向导三步连做」）。
   *
   * <p>**不传＝全显示**（向后兼容：编辑场景与别处直接用这张表单的调用方不受影响）。
   * 传了就只渲染那一步的字段——**字段仍是同一个 Form 里的**，
   * 所以取值与校验逻辑一行不用改（antd 的 Form.Item 即使不渲染也不影响其它字段的取值）。</p>
   */
  step?: 1 | 2 | 3
}

export default function MockInstanceForm({ http, form, editing, onSubmit, step }: MockInstanceFormProps) {
  /** 外部登记（只登记地址，豁免机器必填）——跟随表单值，勾选状态即时变 */
  const externalChecked = !!Form.useWatch('external', form)
  const [nodes, setNodes] = useState<OpsNode[]>([])
  const [pools, setPools] = useState<EnvPool[]>([])
  /** 制品库里的包（运行时选择器的选项）。 */
  const [artifacts, setArtifacts] = useState<ArtifactLite[]>([])
  /** 制品分类目录（S-224）：排序与显示名都从它来。 */
  const [categories, setCategories] = useState<{ code: string; name: string; sortOrder: number }[]>([])
  /** **运行时实现清单**（S-234 P3）：「一种挡板实现」的声明——换实现 = 换这一项。
   * 端口缺省也从它来（此前写死 11000）。 */
  const [runtimes, setRuntimes] = useState<MockRuntime[]>([])
  /** 当前选的运行时（S-234 P3）：端口缺省跟着它走。 */
  const selectedRuntime = Form.useWatch('runtimeCode', form)
  const currentRuntime = useMemo(
    () => runtimes.find((row) => row.code === (selectedRuntime || 'disguiser')),
    [runtimes, selectedRuntime])

  useEffect(() => {
    void (async () => {
      setNodes(((await http.get<{ id: number; name: string; spec?: string }[]>('/api/v1/ops/resources/machines')
      .catch(() => [])) ?? []).map((row) => {
    const spec = parseSpec(row.spec)
    return { id: row.id, name: row.name,
      deviceType: typeof spec.deviceType === 'string' ? spec.deviceType : undefined,
      status: typeof spec.status === 'string' ? spec.status : undefined,
      access: spec.localExec ? 'LOCAL' : 'REMOTE' }
  }))
      // P5/S-215 池合并：环境池在 ops_pool（MOCK 域）；无 ops:view 的用户拿到空列表（池选填，可后补）
      setPools((await http.get<EnvPool[]>('/api/v1/ops/pools?domain=MOCK').catch(() => [])) ?? [])
      setArtifacts((await http.get<ArtifactLite[]>('/api/v1/artifacts').catch(() => [])) ?? [])
      setCategories((await http.get<{ code: string; name: string; sortOrder: number }[]>('/api/v1/artifact-categories').catch(() => [])) ?? [])
      const runtimeList = await mockRuntimes.load(http)
      setRuntimes(runtimeList)
      // **端口缺省取自运行时**（S-234 P3）：此前写死 11000（那也是实现专属的常量）。
      // 只在**还没填端口**时补——用户自己填过的不能被覆盖。
      if (!form.getFieldValue('httpPort')) {
        const fallback = runtimeList.find((row) => row.code === 'disguiser')?.portDefault
        if (fallback) {
          form.setFieldsValue({ httpPort: fallback })
        }
      }
    })()
  }, [http])

  /**
   * 运行时候选：**MOCK 类优先**，其余类别也列出（用户可能把挡板包放在别的分类下——
   * 分类是自定的，S-219 刚落「可自定义类型」）。
   *
   * <p>不按分类过滤掉别的：过滤会让「我明明上传了包却在下拉里看不到」，
   * 而这正是「不支持不同挡板实现」的另一种表现。列出全部、由 label 标出分类即可。</p>
   */
  const runtimeArtifacts = useMemo(() => {
    // **按分类目录的排序**（S-224）：此前按字符串比 `category === 'MOCK'` 排前——
    // 分类既然**数据化**了（可增删改、可排序），排序就该读数据，
    // 而不是把「MOCK 这个 code 特殊」写死在代码里。
    const order = new Map(categories.map((item) => [item.code, item.sortOrder]))
    const rank = (x: ArtifactLite) => order.get(x.category) ?? 999
    return [...artifacts].sort((a, b) => rank(a) - rank(b) || a.name.localeCompare(b.name))
  }, [artifacts, categories])

  /** 部署目标只能选 REMOTE 机器——禁平台本机（S-94）。S-189 起按节点 `access` 判（`kind` 已废） */
  const remoteNodes = useMemo(() => nodes.filter((node) => node.access !== 'LOCAL'), [nodes])
  /** 挂了环境池时，部署机器只能是该池成员（S-97：池治理部署目标） */
  const poolIdValue = Form.useWatch('poolId', form)
  const selectedPool = useMemo(() => pools.find((p) => p.id === poolIdValue) ?? null, [pools, poolIdValue])
  const selectableNodes = useMemo(() => {
    if (!selectedPool || !selectedPool.nodeIds?.length) return remoteNodes
    const members = new Set(selectedPool.nodeIds)
    return remoteNodes.filter((node) => members.has(node.id))
  }, [selectedPool, remoteNodes])

  return (
    // ⚠️ **分步模式下不能 `preserve={false}`**（S-234 P7）：
    // 那是「换实例时清掉旧值」用的；但**分步时字段会随步骤卸载** ⇒
    // `preserve={false}` 会把**用户上一步填的值一起清掉** ⇒
    // 走到第 ③ 步保存时，第 ① 步的「实例名」已经没了 ⇒ **存出一个空名字**。
    // ⇒ **只在整表模式（没传 step）才 preserve={false}**；分步模式用默认的 preserve（卸载保值）。
    <Form form={form} layout="vertical" preserve={step !== undefined}
      initialValues={{ deployForm: 'CONTAINER', external: false }}
      onFinish={onSubmit ? (values) => { void onSubmit(values as Record<string, unknown>) } : undefined}
      onValuesChange={(changed) => {
        // 换池时：① 形态跟着池走；② 已选的机器若不是该池成员，清掉（否则保存时后端会拒）。
        // 只在「池本身发生变化」时做——避免每次敲名字都把机器清空。
        // **换运行时 ⇒ 端口缺省跟着它走**（S-234 P3）：端口是实现的约定
        // （此前写死 11000——那也是实现专属的常量）。
        if ('runtimeCode' in changed) {
          const runtime = runtimes.find((row) => row.code === changed.runtimeCode)
          if (runtime?.portDefault) {
            form.setFieldsValue({ httpPort: runtime.portDefault })
          }
        }
        if (!('poolId' in changed)) return
        const pool = pools.find((p) => p.id === changed.poolId)
        if (pool) {
          form.setFieldsValue({ deployForm: pool.form })
          const current = form.getFieldValue('nodeId')
          if (current && pool.nodeIds && !pool.nodeIds.includes(current)) {
            form.setFieldsValue({ nodeId: undefined })
          }
        }
      }}
    >
      {/* ── 第 ① 步「基本信息」── */}
      {(step === undefined || step === 1) && (
      <>
      <Form.Item name="name" label="实例名" rules={[{ required: true, message: '请输入实例名' }]}>
        <Input id="instance-name" placeholder="如 征信系统挡板" />
      </Form.Item>
      <Space size={10} wrap>
        <Form.Item name="systemCode" label="归属被测系统">
          <Input id="instance-system-code" style={{ width: 220 }} placeholder="sys_system.code，留空=通用" />
        </Form.Item>
      </Space>
      <Form.Item name="external" label="外部已有挡板（只登记，平台不部署）" valuePropName="checked">
        <Switch id="instance-external" />
      </Form.Item>
      <Form.Item name="description" label="说明" getValueFromEvent={(value: string) => value}>
        <MarkdownEditor />
      </Form.Item>
      </>
      )}

      {/* ── 第 ② 步「运行时」── */}
      {(step === undefined || step === 2) && (
      <>
      <Space size={10} wrap>
        {/* **运行时实现**（S-234 P3）：「这个挡板用哪种实现跑」——
            此前**没有这个概念**（实现是写死在代码里的），换实现只能改代码。
            现在它是数据：加一种实现 = 加一条运行时记录。 */}
        <Form.Item name="runtimeCode" label="运行时实现">
          <Select id="instance-runtime" style={{ width: 220 }} allowClear
            placeholder="默认（disguiser）"
            options={runtimes.map((row) => ({ value: row.code, label: row.name }))} />
        </Form.Item>
        <Form.Item name="httpPort" label="交易口">
          <InputNumber id="instance-port" min={1} max={65535} style={{ width: 130 }} />
        </Form.Item>
      </Space>
      {/* **运行时制品**（S-218）：选「用哪个实现跑这个挡板」。
        *
        * <p>**为什么加这个字段**：后端 `mock_instance.deploy_artifact_id` 早就存在，部署时
        * 也真的按它取下载令牌——但**界面从来没让人选过**，报错信息让人「编辑里填『制品 id』」，
        * 可没人知道那个 id 是多少。于是「换一种挡板实现」在数据层做得到、在界面上做不到。
        *
        * <p>故从**制品库**里选（而不是让人手填 id）：制品库是平台统一管「可下发到目标机的包」
        * 的地方，挡板运行时包天然在那儿。选了哪个包当运行时，部署就拉哪个包。</p> */}
      {!externalChecked && (
        <Form.Item name="deployArtifactId" label="运行时制品（用哪个实现跑这个挡板）"
          extra="从制品库里选挡板运行时包（通常分类是 MOCK）；不选则部署会提示「没绑定制品」">
          <Select id="instance-deploy-artifact" style={{ width: 420 }} allowClear
            placeholder="选制品库里的挡板运行时包"
            options={runtimeArtifacts.map((a) => ({
              value: a.id,
              label: `${a.name}${a.version ? ' · ' + a.version : ''}（${categories.find((c) => c.code === a.category)?.name ?? a.category}）`,
            }))} />
        </Form.Item>
      )}
      {/* **工作目录**（S-221）：**此前界面无处填**，但部署与下发的命令模板都要用它
       * （`{workDir}`）——不填就直接抛「该实例没填工作目录（workDir）」。
       * 平台管理的挡板必填；外部登记的挡板不用（平台不往那儿写东西）。 */}
      {!externalChecked && (
        <Form.Item name="workDir" label="工作目录（运行时与交易组落在这儿）"
          rules={[{ required: true, message: '请填写工作目录——部署与下发都要往那里写文件' }]}
          extra="目标机上的绝对路径，如 /opt/hermitix-orbit/mock/pay（jar 与交易组都放这儿）">
          <Input id="instance-work-dir" style={{ width: 420 }} placeholder="/opt/hermitix-orbit/mock/（实例名）" />
        </Form.Item>
      )}
      </>
      )}

      {/* ── 第 ③ 步「部署目标」── */}
      {(step === undefined || step === 3) && (
      <>
      <Space size={10} wrap>
        <Form.Item name="nodeId" label="部署机器（须为独立环境，禁平台本机）"
          rules={[{ required: !externalChecked, message: '请选择部署机器（平台管理的挡板不能部署到平台本机）' }]}>
          <Select id="instance-node" style={{ width: 280 }} allowClear
            placeholder={selectedPool ? '只能选该环境池的成员机器' : '选 REMOTE 机器'}
            options={selectableNodes.map((node) => ({
              value: node.id,
              label: `${node.name}（${node.deviceType ?? '设备'}${node.status ? ' · ' + node.status : ''}）`,
            }))} />
        </Form.Item>
        <Form.Item name="poolId" label="部署环境池（可选）">
          <Select id="instance-pool" style={{ width: 220 }} allowClear placeholder="不选 = 任意 REMOTE 机器"
            options={pools.map((pool) => ({ value: pool.id, label: `${pool.name}（${pool.form}）` }))} />
        </Form.Item>
      </Space>
      <Form.Item name="deployForm" label="部署形态">
        <Select id="instance-deploy-form" style={{ width: 280 }} options={DEPLOY_FORMS} />
      </Form.Item>
      </>
      )}
    </Form>
  )
}

/** 保存用的 payload：外部登记把 `external` 归一成 0/1（后端按数字判）。 */
export function instancePayload(values: Record<string, unknown>) {
  return { ...values, external: values.external ? 1 : 0 }
}

import { useState } from 'react'
import { Alert, Button, Form, Space, Steps, Typography } from 'antd'
import { LeftOutlined, RightOutlined } from '@ant-design/icons'
import MockInstanceForm from './MockInstanceForm'
import type { MockInstanceRow } from './MockInstanceForm'
import type { PluginPageProps } from '@hermitix-orbit/plugin-ui'

/**
 * **新建挡板向导**（S-234 P7）：**三步连做**。
 *
 * <p><b>为什么要向导</b>：原先是一张**平铺表单**（名称 / 归属系统 / 外部登记 / 运行时 /
 * 端口 / 制品 / 工作目录 / 机器 / 池 / 形态 / 说明 十来个字段挤在一屏）⇒
 * 用户面对一堵字段墙，**不知道先填哪个、哪些必填、为什么机器只能选某些**。
 * 决策记录 §三定的是「三步连做」：
 * <b>① 基本信息 → ② 运行时 → ③ 部署目标</b>。</p>
 *
 * <p><b>每步只显示该步的字段</b>（`MockInstanceForm` 的 {@code step} prop），
 * 但**所有字段始终在同一个 Form 里** ⇒ 取值与校验逻辑一行不用改。</p>
 *
 * <p><b>外部登记时第 ② ③ 步跳过</b>——只登记一个已有挡板的地址，平台不部署它，
 * 那两步（运行时 / 部署目标）对它没有意义。</p>
 */

/** 三步的标题。 */
const STEP_TITLES = [
  { title: '基本信息', description: '叫什么、归哪个系统' },
  { title: '运行时', description: '用哪种实现跑、跑在哪个口' },
  { title: '部署目标', description: '装到哪台机器、什么形态' },
]

export interface MockInstanceWizardProps {
  http: PluginPageProps['http']
  form: ReturnType<typeof Form.useForm>[0]
  /** 编辑中的实例；null = 新建 */
  editing: MockInstanceRow | null
  /** 校验通过后的提交（**由调用方真正保存**） */
  onSubmit?: (values: Record<string, unknown>) => void | Promise<void>
  /** 关掉向导（新建完成 / 取消） */
  onClose?: () => void
  /** 保存中（禁用按钮） */
  busy?: boolean
}

export default function MockInstanceWizard({
  http, form, editing, onSubmit, onClose, busy,
}: MockInstanceWizardProps) {
  const [step, setStep] = useState(0)
  // **外部登记**（只登记已有挡板）⇒ 平台不部署 ⇒ 第 ② ③ 步对它没意义。
  //
  // ⚠️ **必须用 `Form.useWatch` 而不是 `form.getFieldValue`**：后者**不是响应式的**——
  // 用户在第 ① 步把「外部已有挡板」打开，组件不会重渲染 ⇒ 步数不变 ⇒
  // 第 ② ③ 步照样出现（正是要避免的）。useWatch 才会跟着表单值变。
  const external = !!Form.useWatch('external', form)

  /** 该实例要走的步数：外部登记只走第 ① 步。 */
  const totalSteps = external ? 1 : 3

  /**
   * 「下一步」：**先校验当前步的字段**再进下一步。
   *
   * <p><b>为什么必须校验</b>：不校验就下一步 ⇒ 用户填到第 ③ 步才发现第 ① 步没填名字，
   * 回头找——**「三步连做」就变成了「填完三步再回去补第一步」**。</p>
   */
  async function next() {
    const fields = fieldsOfStep(step, external)
    try {
      await form.validateFields(fields)
      setStep((current) => Math.min(current + 1, totalSteps - 1))
    } catch {
      // validateFields 会把错误标在字段上（antd 行为）——**不额外提示**
    }
  }

  function back() {
    setStep((current) => Math.max(current - 1, 0))
  }

  function save() {
    if (onSubmit) {
      void onSubmit(form.getFieldsValue() as Record<string, unknown>)
    }
  }

  const isLast = step >= totalSteps - 1

  return (
    <Space direction="vertical" size={12} style={{ display: 'flex', width: '100%' }}>
      <Steps
        size="small"
        current={step}
        items={STEP_TITLES.slice(0, totalSteps).map((item) => ({ ...item }))}
      />

      {external && step === 0 && (
        <Alert
          type="info"
          showIcon
          message="外部已有挡板：只登记它的地址，平台不部署、不启停、不下发"
          description="所以不用填运行时与部署目标——只要基本信息就好。"
        />
      )}

      <MockInstanceForm
        http={http}
        form={form}
        editing={editing}
        onSubmit={onSubmit}
        step={(step + 1) as 1 | 2 | 3}
      />

      <Space>
        {step > 0 && (
          <Button icon={<LeftOutlined />} onClick={back} disabled={busy}>上一步</Button>
        )}
        {!isLast ? (
          <Button type="primary" icon={<RightOutlined />} iconPosition="end"
            onClick={() => void next()} disabled={busy}>下一步</Button>
        ) : (
          <Button type="primary" onClick={save} loading={busy}>保存</Button>
        )}
        {onClose && (
          <Button onClick={onClose} disabled={busy}>取消</Button>
        )}
        <Typography.Text type="secondary" style={{ fontSize: 12 }}>
          第 {step + 1} / {totalSteps} 步
        </Typography.Text>
      </Space>
    </Space>
  )
}

/**
 * 每一步**要校验的字段**。
 *
 * <p>只校验**这一步显示出来的**字段——校验别的步的字段会让用户还没走到那步就被拦。</p>
 */
function fieldsOfStep(step: number, external: boolean): string[] {
  if (external || step === 0) {
    return ['name']
  }
  if (step === 1) {
    return ['httpPort', 'deployArtifactId', 'workDir']
  }
  return ['nodeId']
}

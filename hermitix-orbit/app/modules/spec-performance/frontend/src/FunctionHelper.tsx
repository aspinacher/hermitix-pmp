import { useMemo, useState } from 'react'
import { Button, Input, Modal, Select, Space, Typography, message } from 'antd'

/**
 * **函数助手**（对应 JMeter 的「函数助手对话框」）：选一个内置函数、填参数，生成形如
 * `${__Random(1,100,)}` 的表达式，**复制**或**插入到选中元件的某个文本属性**。
 *
 * <p>覆盖常用的一批 JMeter 内置函数（随机 / 时间 / UUID / 线程号 / 计数器 / 变量 / 属性 / Groovy 等）。
 * JMeter 生成的串是 `${__函数名(参数…)}`；**尾部空参数按 JMeter 口径省略**（`__Random(1,100)` 而非 `(1,100,)`
 * 当留空的尾参就是它默认时……这里按「非空才拼、末尾空参去掉」处理，与 JMeter 一致）。</p>
 */
interface FnParam {
  key: string
  label: string
  placeholder?: string
  /** 默认值（JMeter 里常见默认） */
  fallback?: string
}

interface FnDef {
  name: string
  /** 中文说明（JMeter 里是英文，这里给中文更好懂） */
  label: string
  params: FnParam[]
}

/** 常用内置函数（名字用 JMeter 的原名，拼出来的串能直接被 JMeter 识别）。 */
const FUNCTIONS: FnDef[] = [
  { name: 'Random', label: '随机整数', params: [
    { key: 'min', label: '最小值', placeholder: '1' }, { key: 'max', label: '最大值', placeholder: '100' },
    { key: 'variable', label: '存到变量（可空）' }] },
  { name: 'RandomString', label: '随机字符串', params: [
    { key: 'length', label: '长度', placeholder: '8' },
    { key: 'chars', label: '字符集（可空=全字母数字）' }, { key: 'variable', label: '存到变量（可空）' }] },
  { name: 'time', label: '当前时间', params: [
    { key: 'format', label: '格式', placeholder: 'yyyy-MM-dd HH:mm:ss' },
    { key: 'variable', label: '存到变量（可空）' }] },
  { name: 'timeShift', label: '时间偏移', params: [
    { key: 'format', label: '格式', placeholder: 'yyyy-MM-dd' },
    { key: 'date', label: '基准时间（可空=现在）', placeholder: 'yyyy-MM-dd' },
    { key: 'shift', label: '偏移量', placeholder: 'P1D 或 -1D' }, { key: 'variable', label: '存到变量（可空）' }] },
  { name: 'UUID', label: 'UUID', params: [] },
  { name: 'threadNum', label: '线程号', params: [] },
  { name: 'counter', label: '计数器', params: [
    { key: 'start', label: '起始', placeholder: '1' }, { key: 'increment', label: '步进', placeholder: '1' },
    { key: 'max', label: '最大值（可空）' }, { key: 'referenceName', label: '引用名（可空）' }] },
  { name: 'intSum', label: '整数求和', params: [
    { key: 'a', label: '第一个数', placeholder: '1' }, { key: 'b', label: '第二个数', placeholder: '2' },
    { key: 'variable', label: '存到变量（可空）' }] },
  { name: 'RandomDate', label: '随机日期', params: [
    { key: 'format', label: '格式', placeholder: 'yyyy-MM-dd' },
    { key: 'startDate', label: '起始日期', placeholder: '2020-01-01' },
    { key: 'endDate', label: '结束日期', placeholder: '2030-01-01' }, { key: 'variable', label: '存到变量（可空）' }] },
  { name: 'groovy', label: 'Groovy 表达式', params: [
    { key: 'script', label: '脚本', placeholder: '1 + 1' }, { key: 'variable', label: '存到变量（可空）' }] },
  { name: 'V', label: '变量引用', params: [{ key: 'variable', label: '变量名', placeholder: 'username' }] },
  { name: 'P', label: '属性引用', params: [
    { key: 'property', label: '属性名', placeholder: 'myProp' }, { key: 'default', label: '默认值（可空）' }] },
  { name: 'BeanShell', label: 'BeanShell 表达式', params: [
    { key: 'script', label: '脚本', placeholder: '1 + 1' }, { key: 'variable', label: '存到变量（可空）' }] },
]

/** 生成 `${__name(a,b)}`：非空参数按序拼，**末尾空参去掉**（JMeter 口径）。 */
export function buildFunction(name: string, values: Record<string, string>): string {
  const def = FUNCTIONS.find((item) => item.name === name)
  const parts = (def?.params ?? []).map((param) => (values[param.key] ?? param.fallback ?? '').trim())
  while (parts.length > 0 && parts[parts.length - 1] === '') {
    parts.pop()
  }
  return `\${__${name}(${parts.join(',')})}`
}

export interface InsertTarget { name: string; label: string }

export default function FunctionHelper({
  open, onClose, targets = [], onInsert,
}: {
  open: boolean
  onClose: () => void
  /** 可插入的目标属性（当前选中元件的文本属性） */
  targets?: InsertTarget[]
  onInsert?: (propName: string, text: string) => void
}) {
  const [fnName, setFnName] = useState(FUNCTIONS[0].name)
  const [values, setValues] = useState<Record<string, string>>({})
  const [targetProp, setTargetProp] = useState<string>('')

  const def = useMemo(() => FUNCTIONS.find((item) => item.name === fnName) ?? FUNCTIONS[0], [fnName])
  const expression = buildFunction(fnName, values)

  const pickFunction = (name: string) => {
    setFnName(name)
    setValues({})
  }

  return (
    <Modal
      title="函数助手"
      open={open}
      onCancel={onClose}
      width={720}
      footer={<Button onClick={onClose}>关闭</Button>}
      destroyOnHidden
    >
      <Space orientation="vertical" size={10} style={{ display: 'flex' }}>
        <Space size={8} align="center">
          <Typography.Text style={{ width: 64 }}>函数</Typography.Text>
          <Select style={{ width: 260 }} value={fnName} onChange={pickFunction}
            options={FUNCTIONS.map((item) => ({ value: item.name, label: `__${item.name}（${item.label}）` }))} />
        </Space>
        {def.params.length === 0 ? (
          <Typography.Text type="secondary" style={{ fontSize: 12 }}>该函数没有参数</Typography.Text>
        ) : (
          def.params.map((param) => (
            <Space key={param.key} size={8} align="center">
              <Typography.Text style={{ width: 150 }}>{param.label}</Typography.Text>
              <Input style={{ width: 360 }} placeholder={param.placeholder}
                value={values[param.key] ?? ''}
                onChange={(event) => setValues((prev) => ({ ...prev, [param.key]: event.target.value }))} />
            </Space>
          ))
        )}
        <Space size={8} align="center">
          <Typography.Text style={{ width: 64 }}>生成</Typography.Text>
          <Input readOnly style={{ width: 460, fontFamily: 'monospace' }} value={expression} />
          <Button onClick={() => { void navigator.clipboard?.writeText(expression).then(
            () => message.success('已复制'), () => message.warning('复制失败，请手动选中复制')) }}>复制</Button>
        </Space>
        {onInsert && (
          <Space size={8} align="center">
            <Typography.Text style={{ width: 64 }}>插入到</Typography.Text>
            <Select style={{ width: 260 }} placeholder="选中元件的属性" value={targetProp || undefined}
              onChange={(value) => setTargetProp(value)}
              options={targets.map((target) => ({ value: target.name, label: target.label }))} />
            <Button disabled={!targetProp}
              onClick={() => { onInsert(targetProp, expression); message.success('已插入') }}>插入</Button>
          </Space>
        )}
        <Typography.Text type="secondary" style={{ fontSize: 12 }}>
          生成的串形如 <code>{'${__Random(1,100)}'}</code>，可直接粘进 JMeter 元件的任意字段（路径 / 参数 / 断言等）。
        </Typography.Text>
      </Space>
    </Modal>
  )
}

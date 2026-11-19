import { Button, Checkbox, Divider, Empty, Input, Select, Space, Table, Typography } from 'antd'
import { COMMENTS, DEFS } from './elementDescriptors'
import type { Def, Field, JmxPropLike, PanelNode, Section } from './elementDescriptors'

/**
 * **JMeter 风格的元件属性面板**（1:1 照 JMeter 5.6 的属性面板排版）：选中元件后，右侧按**元件类型**
 * 渲染 JMeter 那套带标签的表单——不是一张原始属性表。
 *
 * <p>**S-290 P0**：各元件类型的表单定义已抽到 `elementDescriptors.ts`（描述符数据模块）——
 * **JMeter 出新插件元件 = 在描述符表里加一条 Def，本组件零改动**；未登记的类型退回
 * **原始属性表**（保底不丢功能）。每条字段按 JMeter 的 **属性名**绑定（`HTTPSampler.domain` …），
 * 值不存在时保存会**新建**该属性（后端 `JmxElements.apply` 是 upsert）。</p>
 *
 * <p>表单**是编辑态**（JMeter GUI 也能改）——顶部的「名称 / 注释 / 启用」与各字段改动都进
 * `attrs` / `props`，点「保存元件」落成一版新脚本。嵌套集合（参数表、用户定义的变量、循环控制器）
 * 这里只读提示（本面板不编辑 collection）。</p>
 */
export type { Def, Field, JmxPropLike, PanelNode, Section }

interface Props {
  node: PanelNode
  /** 元件属性（testname / enabled） */
  attrs: Record<string, string>
  onAttr: (name: string, value: string) => void
  props: JmxPropLike[]
  /** 改一个标量属性（不存在则新建） */
  onProp: (tag: string, name: string, value: string) => void
  canManage: boolean
  fontSize?: number
}

/** 按元素类型查面板定义；未知类型返回 null（走兜底原始表） */
function defOf(type: string): Def | null {
  return DEFS[type] ?? null
}

export default function JmxElementPanel({ node, attrs, onAttr, props, onProp, canManage, fontSize, overrides }: Props & {
  /** S-290 P1：sys_config 下发的元件描述符覆盖（类型 → Def）——优先于内置 DEFS */
  overrides?: Record<string, unknown>
}) {
  const def = (overrides?.[node.type] as Def | undefined) ?? defOf(node.type)
  const comments = attrs['TestElement.comments'] ?? ''
  const enabled = attrs['enabled'] !== 'false'

  function setAttr(name: string, value: string) {
    onAttr(name, value)
  }

  function propValue(prop: string): string {
    const hit = props.find((item) => item.name === prop)
    return hit?.value ?? ''
  }

  function setProp(field: Field, value: string) {
    onProp(field.tag, field.prop, value)
  }

  if (!def) {
    // 兜底：未登记的元件类型 → 原始属性表（保底不丢功能）
    return <RawPropTable props={props} canManage={canManage} onProp={onProp} />
  }

  return (
    <div style={{ fontSize, display: 'flex', flexDirection: 'column', gap: 8, padding: 4 }}>
      <Space size={12} wrap>
        <Typography.Text>名称：</Typography.Text>
        <Input style={{ width: 260 }} value={node.name} disabled={!canManage}
          onChange={(event) => setAttr('testname', event.target.value)} />
        <Checkbox checked={enabled} disabled={!canManage}
          onChange={(event) => setAttr('enabled', event.target.checked ? 'true' : 'false')}>启用</Checkbox>
        <Typography.Text type="secondary">{node.type}</Typography.Text>
      </Space>
      <Divider style={{ margin: '4px 0' }} />
      {def.sections.map((section, index) => (
        <div key={index}>
          {section.title && <Divider style={{ margin: '4px 0' }}>{section.title}</Divider>}
          <Space orientation="vertical" size={6} style={{ width: '100%' }}>
            {[COMMENTS, ...section.fields].map((field) => (
              <FieldRow key={field.prop} field={field} value={
                field === COMMENTS ? comments : propValue(field.prop)}
                bool={field.control === 'bool'} disabled={!canManage}
                onChange={(value) => field === COMMENTS ? setAttr('TestElement.comments', value) : setProp(field, value)} />
            ))}
          </Space>
        </div>
      ))}
      {def.nested?.map((item) => (
        <Typography.Paragraph key={item.prop} type="secondary" style={{ marginBottom: 0, fontSize: 12 }}>
          {item.label}：嵌套集合，本面板暂只读（结构由脚本 XML 维护）
        </Typography.Paragraph>
      ))}
    </div>
  )
}

/** 单条字段行：label + 控件（text / number / bool / select / textarea） */
function FieldRow({ field, value, bool, disabled, onChange }: {
  field: Field
  value: string
  bool: boolean
  disabled: boolean
  onChange: (value: string) => void
}) {
  const width = field.width ?? 260
  return (
    <Space size={8} align="start">
      <Typography.Text style={{ minWidth: 220, fontSize: 12 }}>{field.label}</Typography.Text>
      {bool ? (
        <Checkbox checked={value === 'true'} disabled={disabled}
          onChange={(event) => onChange(event.target.checked ? 'true' : 'false')} />
      ) : field.control === 'select' ? (
        <Select style={{ width }} value={value || undefined} disabled={disabled} allowClear
          options={field.options} onChange={(v) => onChange(v ?? '')} />
      ) : field.control === 'textarea' ? (
        <Input.TextArea style={{ width }} rows={4} value={value} disabled={disabled}
          onChange={(event) => onChange(event.target.value)} />
      ) : (
        <Input style={{ width }} value={value} disabled={disabled} type={field.control === 'number' ? 'number' : 'text'}
          onChange={(event) => onChange(event.target.value)} />
      )}
      {field.hint && <Typography.Text type="secondary" style={{ fontSize: 12 }}>{field.hint}</Typography.Text>}
    </Space>
  )
}

/** 兜底：未登记元件类型的原始属性表（保底不丢功能） */
function RawPropTable({ props, canManage, onProp }: {
  props: JmxPropLike[]
  canManage: boolean
  onProp: (tag: string, name: string, value: string) => void
}) {
  if (props.length === 0) {
    return <Empty description="该元件暂无属性" />
  }
  return (
    <Table
      size="small"
      rowKey={(row) => row.tag + row.name}
      dataSource={props}
      pagination={false}
      columns={[
        { title: '类型', dataIndex: 'tag', width: 110 },
        { title: '属性名', dataIndex: 'name', width: 260 },
        {
          title: '值', dataIndex: 'value',
          render: (value: string | undefined, row: JmxPropLike) => canManage ? (
            <Input size="small" defaultValue={value ?? ''}
              onBlur={(event) => onProp(row.tag, row.name, event.target.value)} />
          ) : <Typography.Text>{value ?? '—'}</Typography.Text>,
        },
      ]}
    />
  )
}

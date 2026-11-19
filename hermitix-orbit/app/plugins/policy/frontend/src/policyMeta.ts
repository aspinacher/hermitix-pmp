/**
 * 测试规范前端**唯一**的元数据表：规则类型 / 严格度 / 谓词库 + 各谓词的参数形状。
 *
 * <p><b>为什么单独一份</b>：规则编辑器（参数按谓词动态渲染）、规则列表（类型 / 严格度着色）、
 * 说明文案三处都要用同一套定义。各写一份必然漂移——改这里即全局生效（与后端
 * {@code PolicyEngine.registerBuiltins()} 的白名单**一一对应**，改后端谓词库时同步这里）。</p>
 *
 * <p>谓词参数与后端 {@code PolicyEngine} 里各谓词读取的 key 完全一致（如 {@code requiredField}
 * 读 {@code params.field}）；params 落库时序列化为 **JSON 字符串**（后端 {@code params} 列是 text）。</p>
 */

/** 规则类型（对应 `pm_policy_rule.type`，取值由后端 `PolicyRuleUpsert` 校验）。 */
export const RULE_TYPES: { value: string; label: string; color: string }[] = [
  { value: 'MANDATORY', label: '必填 / 必须关联', color: 'blue' },
  { value: 'GATE', label: '准入 / 准出', color: 'geekblue' },
  { value: 'TRANSITION', label: '状态流转守卫', color: 'orange' },
  { value: 'REVIEW', label: '需评审通过', color: 'purple' },
]

export const RULE_TYPE_LABEL: Record<string, string> = Object.fromEntries(
  RULE_TYPES.map((t) => [t.value, t.label]))
export const RULE_TYPE_COLOR: Record<string, string> = Object.fromEntries(
  RULE_TYPES.map((t) => [t.value, t.color]))

/** 严格度（对应 `pm_policy_rule.strictness`）：WARN 放行留痕 / BLOCK 短路拒绝。 */
export const STRICTNESS: { value: string; label: string; color: string }[] = [
  { value: 'WARN', label: '提醒（WARN）', color: 'gold' },
  { value: 'BLOCK', label: '阻断（BLOCK）', color: 'red' },
]
export const STRICTNESS_LABEL: Record<string, string> = Object.fromEntries(
  STRICTNESS.map((s) => [s.value, s.label]))
export const STRICTNESS_COLOR: Record<string, string> = Object.fromEntries(
  STRICTNESS.map((s) => [s.value, s.color]))

/** 常见作用对象（`target`，形如 `实体:动作`）；自由填写，这只是补全建议。 */
export const TARGET_SUGGESTIONS = [
  'defect:create', 'defect:transition', 'defect:update',
  'plan:execute', 'report:archive', 'case:review',
]

/** 一个谓词参数的编辑形状（决定编辑器渲染什么控件）。 */
export interface ParamField {
  /** 后端谓词读取的 key（如 `field`） */
  name: string
  label: string
  /** text 输入框 / number 数字 / list 多值标签 / select 下拉 */
  kind: 'text' | 'number' | 'list' | 'select'
  placeholder?: string
  /** kind=select 时的候选项 */
  options?: { value: string; label: string }[]
}

/** 谓词描述：与后端白名单一一对应。 */
export interface PredicateMeta {
  value: string
  label: string
  params: ParamField[]
  /** 该谓词的额外说明（如「MVP 阶段恒通过」） */
  note?: string
}

/**
 * 内置谓词库（顺序与后端 `PolicyEngine.registerBuiltins()` 对齐）。
 * 后端没有的谓词名 = 配置错误，引擎会记为不通过但不阻断——这里只列真实可用的。
 */
export const PREDICATES: PredicateMeta[] = [
  { value: 'requiredField', label: '字段非空', params: [
    { name: 'field', label: '字段名', kind: 'text', placeholder: '如 steps（创建缺陷须填复现步骤）' } ] },
  { value: 'requiredFieldIf', label: '条件必填', params: [
    { name: 'whenField', label: '条件字段', kind: 'text' },
    { name: 'whenValue', label: '条件值', kind: 'text', placeholder: '字段等于该值时触发' },
    { name: 'thenField', label: '必填字段', kind: 'text' } ] },
  { value: 'linkedEntity', label: '必须已关联对象', params: [
    { name: 'entityType', label: '关联对象类型', kind: 'select', options: [
      { value: 'CASE', label: '测试用例（CASE）' },
      { value: 'PERF_EXECUTION', label: '性能执行（PERF_EXECUTION）' } ] } ],
    note: '依赖缺陷关联链路；对象类型须与 defect_link.ref_type 一致' },
  { value: 'childCountAtLeast', label: '子项数量下限', params: [
    { name: 'table', label: '子项表', kind: 'text', placeholder: '如 defect_link' },
    { name: 'idColumn', label: '外键列', kind: 'text', placeholder: '如 defect_id' },
    { name: 'minCount', label: '最少数量', kind: 'number' } ],
    note: '表名 / 列名是管理员配置的受信内容' },
  { value: 'statusIn', label: '状态在集合内', params: [
    { name: 'statuses', label: '允许状态', kind: 'list', placeholder: '回车添加，如 VERIFIED' } ] },
  { value: 'ownerSet', label: '责任人已设置', params: [
    { name: 'ownerField', label: '责任人字段', kind: 'text', placeholder: '如 owner' } ] },
  { value: 'approved', label: '评审已通过', params: [], note: 'MVP 阶段恒通过（暂不阻断）' },
  { value: 'executionPassed', label: '关联执行须成功', params: [], note: 'MVP 阶段恒通过（暂不阻断）' },
  { value: 'timeWindowOpen', label: '时间窗开放', params: [], note: 'MVP 阶段恒通过（暂不阻断）' },
]

export const PREDICATE_LABEL: Record<string, string> = Object.fromEntries(
  PREDICATES.map((p) => [p.value, p.label]))

export function predicateMeta(name: string | undefined): PredicateMeta | undefined {
  return PREDICATES.find((p) => p.value === name)
}

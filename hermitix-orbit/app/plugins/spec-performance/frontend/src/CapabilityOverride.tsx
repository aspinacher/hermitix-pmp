import { Checkbox, Collapse, Space, Tag, Typography } from 'antd'
import { useMemo } from 'react'

/**
 * **能力块覆盖**（S-234 P4 / S-229 ②）——让**场景自己**决定显哪些高级配置块。
 *
 * <p><b>为什么需要它</b>：此前高级配置块该显哪些**完全由引擎的 {@code capabilities} 决定**
 * ⇒ 管理员改一下引擎的能力集，**所有用它的场景界面都跟着变**——
 * 而用户 2026-11-08 的原话是「压测引擎的组件与制品、**场景配置**的关系应该是可以配置的」。
 * ⇒ 口径＝「**引擎默认 + 场景覆盖**」（照 27 册 {@code perf_survey_field}）：
 * <b>留空 = 继承引擎</b>（存量行为不变）；勾了 = 以场景为准。</p>
 *
 * <p><b>为什么单独一个文件</b>：{@code PerfScenarioEditor.tsx} 已 2800+ 行
 * （S-210 的 500 行门禁是**结构债**，本项不背锅但也不让它更糟）。</p>
 */

/** 能力码全集——与后端 `PerfSupport.ENGINE_CAPABILITIES` 同一套词。 */
const CAPABILITY_OPTIONS: { value: string; label: string }[] = [
  { value: 'listeners', label: '监听器白名单' },
  { value: 'engineVersion', label: '执行引擎版本' },
  { value: 'sink', label: '结果输出' },
  { value: 'hosts', label: '域名绑定' },
  { value: 'variables', label: '变量' },
]

export interface CapabilityOverrideProps {
  /** 引擎声明的默认能力集（勾选的**基线**）。 */
  engineCaps: string[]
  /** 本场景的覆盖集（**空 = 继承引擎**）。 */
  overrides: string[]
  canManage: boolean
  /** 改了就回调（**空数组 = 回到继承**）。 */
  onChange: (next: string[]) => void
}

/**
 * **场景上下文**（S-236 减行用）：调用方只需给这几样，组件自己组装 props。
 *
 * <p><b>为什么要这一层</b>：{@code PerfScenarioEditor.tsx} 已 2800+ 行，
 * 而门禁是「只降不升」⇒ 任何新功能都会撞线。把「能力块覆盖」这块 UI 的
 * **组装细节**收进组件文件，调用方那侧就只剩一行。</p>
 */
export interface CapabilityOverrideContext {
  engineCaps: string[]
  overrides: string[]
  canManage: boolean
  onChange: (next: string[]) => void
}

/**
 * 能力块覆盖编辑器（折叠收起，默认收起——**别在高级配置页一进来就占一屏**）。
 */
export default function CapabilityOverride({
  engineCaps, overrides, canManage, onChange,
}: CapabilityOverrideProps) {
  /** 实际生效的能力集＝覆盖集非空则用它，否则用引擎默认。 */
  const effective = useMemo(
    () => (overrides.length > 0 ? overrides : engineCaps),
    [overrides, engineCaps],
  )

  /** 勾选变化：以「当前生效集」为基准改，**结果写进覆盖集**（≠ 引擎默认时才叫覆盖）。 */
  const toggle = (code: string, checked: boolean) => {
    const next = effective.includes(code)
      ? effective.filter((item) => item !== code)
      : [...effective, code]
    // 与引擎默认**完全一致** ⇒ 回到「继承」（覆盖集清空）
    const sameAsEngine = next.length === engineCaps.length
      && next.every((item) => engineCaps.includes(item))
    onChange(sameAsEngine ? [] : next)
  }

  return (
    <Collapse
      size="small"
      items={[{
        key: 'caps',
        label: (
          <Space size={8} wrap>
            <Typography.Text style={{ fontSize: 13 }}>高级配置块</Typography.Text>
            {overrides.length > 0
              ? <Tag color="blue">本场景已覆盖</Tag>
              : <Tag>继承引擎</Tag>}
            <Typography.Text type="secondary" style={{ fontSize: 12 }}>
              {effective.length > 0
                ? `当前显示：${effective.map((code) => CAPABILITY_OPTIONS.find((o) => o.value === code)?.label ?? code).join('、')}`
                : '当前引擎未声明能力，只显示通用项'}
            </Typography.Text>
          </Space>
        ),
        children: (
          <Space direction="vertical" size={4} style={{ display: 'flex' }}>
            <Typography.Text type="secondary" style={{ fontSize: 12 }}>
              默认按引擎「{engineCaps.length > 0 ? '声明的能力' : '（未声明）'}」显示；这里可以按本场景调整。
              清空勾选＝回到继承引擎。
            </Typography.Text>
            <Space size={16} wrap>
              {CAPABILITY_OPTIONS.map((option) => (
                <Checkbox
                  key={option.value}
                  id={`cap-${option.value}`}
                  checked={effective.includes(option.value)}
                  disabled={!canManage}
                  onChange={(event) => toggle(option.value, event.target.checked)}
                >
                  {option.label}
                </Checkbox>
              ))}
            </Space>
          </Space>
        ),
      }]}
    />
  )
}

export function useCapabilitySet(engineCaps: string[] | undefined, overrides: string[] | undefined): Set<string> {
  return useMemo(() => {
    const own = overrides ?? []
    if (own.length > 0) {
      return new Set(own)
    }
    return new Set(engineCaps ?? [])
  }, [engineCaps, overrides])
}

/** 高级配置：超时与响应码 */
interface AdvancedSettings {
  connectTimeoutMs?: number; responseTimeoutMs?: number; aggregateSec?: number; responseCodes?: string
  /** 执行**日志级别**（JMeter 的 log level）：跑之前落到执行机 JMeter 的根 logger。默认 ERROR */
  logLevel?: string
  /** **本场景覆盖引擎的能力集**（S-234 P4 / S-229 ②）：**空 = 继承引擎默认**。 */
  capOverrides?: string[]
  /** S-108 余·通用块：引擎进程附加命令行参数（引擎无关，原样透传）。 */
  commandLine?: string
  /** S-108 余·通用块：配置文件区——场景资源文件中标记为配置文件的 id 集（复用 S-117 资源文件机制）。 */
  configFileIds?: number[]
  /** S-108 余·通用块：端口映射条目（宿主端口↔执行端口；执行语义随各引擎适配器）。 */
  portMappings?: { host: number; target: number; protocol?: string }[]
}

export type { AdvancedSettings }

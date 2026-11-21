import { useMemo } from 'react'
import { AutoComplete, Divider, Space, Typography } from 'antd'

/**
 * **执行引擎版本选择**（能力 `engineVersion`）——指定 JMeter / JDK 的**安装目录名**即走外部进程引擎。
 *
 * <p><b>为什么单独一个组件</b>：{@code PerfScenarioEditor.tsx} 已 2800+ 行（S-210 的 500 行门禁
 * 是**结构债**，本项不背锅但也不让它更糟）——版本选择这块自成一体，抽出后两边都好读。</p>
 *
 * <p><b>S-222 的关键改动</b>：下拉**优先列「已登记的安装包」**（引擎管理页上传过的）——
 * 它们**真存在**，服务端会按包回填安装目录名，与真实存在的包对得上；
 * 「建议清单」（{@code perf.engine.jmeter.versions} 那个配置项）只是一串文本，
 * **可能没上传过**：填了它平台不报错，跑到执行机才炸「版本目录不存在」。
 * 两组分开摆，用户一眼看得出哪个可靠。自由填仍保留（执行机上手工装的环境）。</p>
 */

/** 一份已登记的安装包。 */
export interface EnginePackLite {
  id: number
  engineCode: string
  version: string
}

/** 版本选择这一块的数据与回调。 */
export interface EngineVersionPickerProps {
  /** 当前选择（目录名 + pack 引用）。 */
  value: { jmeter: string; jdk: string; jmeterPackId?: number | null; jdkPackId?: number | null }
  /** 变更回调。 */
  onChange: (next: { jmeter: string; jdk: string; jmeterPackId?: number | null; jdkPackId?: number | null }) => void
  /** 已登记的安装包清单（平台级）。 */
  packs: EnginePackLite[]
  /** JMeter 的建议清单（来自基础配置 `perf.engine.jmeter.versions`）。 */
  jmeterVersions: string[]
  /** JDK 的建议清单（来自基础配置 `perf.engine.jdk.versions`）。 */
  jdkVersions: string[]
  /** 只读（无管理权时）。 */
  disabled: boolean
}

export default function EngineVersionPicker({
  value, onChange, packs, jmeterVersions, jdkVersions, disabled,
}: EngineVersionPickerProps) {
  /**
   * 版本下拉的候选：**已登记的安装包**排前面（它们真存在），建议清单的候选排后面。
   *
   * <p><b>为什么分两组</b>：已登记的包是**真存在**的（服务端会按它回填目录名，与包对得上）；
   * 建议清单只是一串文本，**可能没上传过**——填了它平台不报错，跑到执行机才炸
   * 「版本目录不存在」。两组分开摆，用户一眼看得出哪个可靠。</p>
   */
  const versionOptions = useMemo(() => {
    const build = (engineCode: string, suggested: string[]) => {
      const forEngine = packs.filter((pack) => pack.engineCode === engineCode)
      const used = new Set(forEngine.map((pack) => pack.version))
      return [
        ...forEngine.map((pack) => ({ value: pack.version, label: `${pack.version}（已登记）` })),
        ...suggested.filter((item) => !used.has(item)).map((item) => ({ value: item, label: `${item}（建议清单）` })),
      ]
    }
    return { jmeter: build('jmeter', jmeterVersions), jdk: build('jdk', jdkVersions) }
  }, [packs, jmeterVersions, jdkVersions])

  return (
    <>
      <Divider style={{ margin: '4px 0' }}>执行引擎（可更换 JMeter / JDK 版本）</Divider>
      <Space wrap size={16} align="center">
        <Space size={6}>
          <Typography.Text>JMeter 版本</Typography.Text>
          <AutoComplete style={{ width: 240 }} disabled={disabled} allowClear
            placeholder="安装目录名，如 apache-jmeter-5.6.3" value={value.jmeter}
            options={versionOptions.jmeter}
            onChange={(next: string) => onChange({
              ...value, jmeter: next ?? '', jmeterPackId: null,
            })} />
        </Space>
        <Space size={6}>
          <Typography.Text>JDK 版本</Typography.Text>
          <AutoComplete style={{ width: 240 }} disabled={disabled} allowClear
            placeholder="安装目录名，如 jdk8u492-b08" value={value.jdk}
            options={versionOptions.jdk}
            onChange={(next: string) => onChange({
              ...value, jdk: next ?? '', jdkPackId: null,
            })} />
        </Space>
      </Space>
      <Typography.Text type="secondary" style={{ fontSize: 12 }}>
        **下拉优先列「已登记的安装包」**（引擎管理页上传过的）——选了它，服务端会按包**回填**
        安装目录名，与真实存在的包**对得上**；下拉里也留着「建议清单」里的候选
        （`perf.engine.jmeter.versions` 配置项），仍可自由填（执行机上手工装的环境）。
        填的是**安装目录名**（不是版本号）：执行机在其安装基目录下按这个名字找 JMeter / JDK，
        起 `java -jar ApacheJMeter.jar` 外部进程跑——于是同一套脚本能**换 JMeter / JDK 版本**。
        留空则用执行机的默认引擎。注意：**外部引擎暂不支持下面的「结果输出」**。
      </Typography.Text>
    </>
  )
}

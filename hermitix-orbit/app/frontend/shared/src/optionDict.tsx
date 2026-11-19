import { useCallback, useEffect, useState } from 'react'
import { Button, Input, Modal, Typography, message } from 'antd'
import { SettingOutlined } from '@ant-design/icons'

/**
 * **业务字典（选项列表）**：平台把「可自定义的分类 / 类型 / 优先级 / 状态」统一存成 `sys_config` 里的一条
 * 逗号串（`值:显示名`，留空用内置默认）。这里提供三样东西，让各模块在**自己的界面**上就能增删改选项，
 * 而不必去「系统设置 › 业务字典」：
 *
 * <ul>
 *   <li>{@link parseOptions} / {@link serializeOptions}：解析与序列化；</li>
 *   <li>{@link useOptions}：读取某字典键（带内置默认、失败兜底）；</li>
 *   <li>{@link OptionDictEditor}：一个「…选项」小按钮 + 弹窗，就地编辑该列表。</li>
 * </ul>
 *
 * <p>写入走内核 `PUT /api/v1/system/config`（**仅平台管理员**），故编辑入口按 `isAdmin` 显隐。</p>
 */
export interface Option {
  value: string
  label: string
}

/** 字典读写所需的**最小** http 能力（插件页的 `PluginPageProps.http` 与宿主页的 `http` 都满足）。 */
export interface DictHttp {
  get<T>(url: string, params?: Record<string, unknown>): Promise<T>
  put<T>(url: string, body?: unknown): Promise<T>
}

/** 解析 `值:显示名` 逗号串；空则用内置默认串。 */
export function parseOptions(raw: string | undefined, fallback: string): Option[] {
  const source = (raw ?? '').trim() || fallback
  return source
    .split(',')
    .map((item) => item.trim())
    .filter(Boolean)
    .map((item) => {
      const index = item.indexOf(':')
      return index < 0
        ? { value: item, label: item }
        : { value: item.slice(0, index).trim(), label: item.slice(index + 1).trim() }
    })
}

/** 序列化回 `值:显示名` 逗号串（值与显示名相同只写一次）。 */
export function serializeOptions(options: Option[]): string {
  return options
    .map((option) => (option.value === option.label ? option.value : `${option.value}:${option.label}`))
    .join(',')
}

/** 读取某字典键：给内置默认，拉到配置后覆盖；失败保持默认。返回 `reload` 供「就地编辑」保存后刷新。 */
export function useOptions(http: DictHttp, key: string, fallback: string) {
  const [options, setOptions] = useState<Option[]>(() => parseOptions(undefined, fallback))
  const reload = useCallback(() => {
    http
      .get<Record<string, string>>('/api/v1/system/config')
      .then((config) => setOptions(parseOptions(config[key], fallback)))
      .catch(() => setOptions(parseOptions(undefined, fallback)))
  }, [http, key, fallback])
  useEffect(() => {
    reload()
  }, [reload])
  return { options, reload }
}

/** 读取整份配置里某键的**原始串**（编辑弹窗预填用）。 */
async function readRaw(http: DictHttp, key: string, fallback: string): Promise<string> {
  try {
    const config = await http.get<Record<string, string>>('/api/v1/system/config')
    return config[key] ?? fallback
  } catch {
    return fallback
  }
}

/**
 * 「…选项」小按钮 + 弹窗：就地编辑一个字典键。**只给管理员**用（写平台配置）——调用方按 `isAdmin` 决定是否渲染。
 */
export function OptionDictEditor({ http, configKey, fallback, label, onSaved }: {
  http: DictHttp
  /** `sys_config` 的字典键（如 `testcase.caseType.options`） */
  configKey: string
  /** 内置默认串（留空时兜底、弹窗预填） */
  fallback: string
  /** 按钮文案（如「用例类型选项」） */
  label: string
  /** 保存成功后的回调（页面据此重新读取选项） */
  onSaved?: () => void
}) {
  const [open, setOpen] = useState(false)
  const [text, setText] = useState('')
  const [saving, setSaving] = useState(false)

  async function openEditor() {
    setText(await readRaw(http, configKey, fallback))
    setOpen(true)
  }

  async function save() {
    setSaving(true)
    try {
      await http.put('/api/v1/system/config', { [configKey]: text.trim() })
      message.success('已保存')
      setOpen(false)
      onSaved?.()
    } catch (cause) {
      message.error((cause as Error).message)
    } finally {
      setSaving(false)
    }
  }

  return (
    <>
      <Button size="small" icon={<SettingOutlined />} onClick={() => void openEditor()}>{label}</Button>
      <Modal
        title={label}
        open={open}
        onCancel={() => setOpen(false)}
        onOk={() => void save()}
        confirmLoading={saving}
        width={560}
      >
        <Typography.Paragraph type="secondary" style={{ fontSize: 12 }}>
          逗号分隔；写 <Typography.Text code>值:显示名</Typography.Text> 可自定义显示文本（如
          <Typography.Text code>HIGH:高</Typography.Text>）。留空用内置默认。
        </Typography.Paragraph>
        <Input.TextArea autoSize={{ minRows: 4, maxRows: 12 }} value={text} onChange={(event) => setText(event.target.value)} />
      </Modal>
    </>
  )
}

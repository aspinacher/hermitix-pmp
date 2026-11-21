import { useCallback, useState } from 'react'
import { Checkbox, Input, Modal, Space, Typography, message } from 'antd'
import { showError } from '@hermitix-orbit/plugin-ui'
import type { PluginPageProps } from '@hermitix-orbit/plugin-ui'
import { SKIP_OVERWRITE_KEY, b64ToText, scriptKindFor, textToB64 } from './scenarioModel'
import type { ScenarioFile, ScriptVersion } from './scenarioModel'

// **脚本与文件域的状态与处理器**（S-217Ⓑ 前置拆分，S-210 口径：只搬家不改行为）：
// 场景文件 / 脚本版本 / 双选择弹窗 / 上传下载 / 在线编辑——由页面组件**无条件调用**，
// 状态生命周期与钩子序不变；parseJmx / load 等编排件仍归页面本体，经参数传入。

export function useScenarioFiles({ http, base, setBusy, load, parseJmx, content, saveScriptContent, scriptFormat }: {
  http: PluginPageProps['http']
  base: string
  setBusy: (v: boolean) => void
  load: () => Promise<void>
  parseJmx: () => Promise<void>
  content: string
  saveScriptContent: (note?: string) => Promise<void>
  /** 当前引擎的脚本格式（S-217Ⓑ）：脚本文件按它派生的 kind 过滤 / 上传（jmx 引擎下与拆分前行为一致） */
  scriptFormat: string
}) {
  const [files, setFiles] = useState<ScenarioFile[]>([])
  const [versions, setVersions] = useState<ScriptVersion[]>([])
  /** 「已存在的文件」对话框：勾选 / 搜索 / 分页（只列本场景的文件） */
  const [pickerOpen, setPickerOpen] = useState(false)
  const [pickerSearch, setPickerSearch] = useState('')
  const [pickerPage, setPickerPage] = useState(1)
  const [pickerChecked, setPickerChecked] = useState<number[]>([])
  /** 「选择脚本」弹窗（按引擎格式出对应后缀的脚本文件）：单选（一个场景同时只有一个脚本生效） */
  const [jmxPickerOpen, setJmxPickerOpen] = useState(false)
  const [jmxSearch, setJmxSearch] = useState('')
  const [jmxChecked, setJmxChecked] = useState<number | null>(null)
  /** 两个弹窗的范围：默认只看本场景，可切到「本项目」看全部（项目文件带所属场景） */
  const [pickerScope, setPickerScope] = useState<'scene' | 'project'>('scene')
  const [jmxScope, setJmxScope] = useState<'scene' | 'project'>('scene')
  const [projectFiles, setProjectFiles] = useState<ScenarioFile[]>([])
  const [kind, setKind] = useState('DATA')
  /** 资源文件**在线编辑**（S-117）：打开中的文本文件 + 编辑器内容 + 忙标记 */
  const [textFile, setTextFile] = useState<ScenarioFile | null>(null)
  const [textValue, setTextValue] = useState('')
  const [textBusy, setTextBusy] = useState(false)

  /** 当前引擎脚本格式对应的文件 kind（S-217Ⓑ：jmx→JMX / k6 等脚本→JS / 其余→SCRIPT）——jmx 引擎下仍是 'JMX' */
  const scriptKind = scriptKindFor(scriptFormat)
  /** 本场景的脚本文件（按**当前引擎**的 kind 过滤，不再写死 JMX） */
  const scriptFiles = files.filter((file) => file.kind === scriptKind)
  /** 当前生效的脚本文件（同一场景同时只有一个生效） */
  const currentScript = scriptFiles.find((file) => file.active === 1)
  const resourceFiles = files.filter((file) => file.kind !== scriptKind)
  /** 对话框里按名称过滤后的资源文件（只含本场景的文件） */
  const pickerRows = pickerSearch
    ? resourceFiles.filter((file) => (file.filename ?? '').toLowerCase().includes(pickerSearch.toLowerCase()))
    : resourceFiles
  const latestVersion = versions.length > 0 ? Math.max(...versions.map((v) => v.version)) : undefined
  /** **生效版本**（S-18：切版本＝改指针，后端在版本列表里标 `active`）——无标则回落最新 */
  const activeVersion = versions.find((v) => v.active === 1)?.version ?? latestVersion

  /** 上传成功后默认选中刚传的文件：脚本类 → 脚本单选框；资源文件 → 「已存在的文件」勾选框（压缩包可能解出多个）。 */
  function selectUploaded(kind: string, ids: number[]) {
    if (ids.length === 0) {
      return
    }
    if (kind === scriptKind) {
      setJmxChecked(ids[0])
    } else {
      // 资源文件列表按 id 倒序（新文件在最前）——回到第一页让刚传的文件可见
      setPickerPage(1)
      setPickerChecked((prev) => [...prev, ...ids.filter((id) => !prev.includes(id))])
    }
  }

  /** 上传收尾：选中刚传的文件；参数化文件若传的是压缩包，提示解出了几个。 */
  function afterUpload(kind: string, created?: { id: number; ids?: number[]; files?: string[] }) {
    const ids = created?.ids ?? (created?.id ? [created.id] : [])
    if (kind === 'DATA' && (created?.files?.length ?? 0) > 1) {
      message.success(`已从压缩包解出 ${created?.files?.length} 个参数化文件`)
    } else {
      message.success('文件已上传')
    }
    selectUploaded(kind, ids)
  }

  async function uploadFile(file: File, uploadKind: string) {
    type UploadResult = { id: number; ids?: number[]; files?: string[] }
    try {
      const created = await http.upload<UploadResult>(`${base}/files`, file, { kind: uploadKind })
      await load()
      afterUpload(uploadKind, created)
    } catch (cause) {
      const api = cause as { code?: number }
      // 同名冲突（1005）：确认后带 overwrite 重传（工作 C）
      if (api?.code === 1005 && (await confirmOverwrite(file.name))) {
        try {
          const created = await http.upload<UploadResult>(`${base}/files`, file,
            { kind: uploadKind, overwrite: 'true' })
          await load()
          afterUpload(uploadKind, created)
        } catch (retryCause) {
          showError(retryCause)
        }
        return
      }
      if (api?.code !== 1005) {
        showError(cause)
      }
    }
  }

  /** 同名文件冲突：弹确认（可勾「不再提示」）。返回是否覆盖。 */
  function confirmOverwrite(filename: string): Promise<boolean> {
    if (localStorage.getItem(SKIP_OVERWRITE_KEY) === 'true') {
      return Promise.resolve(true)
    }
    return new Promise((resolve) => {
      let skip = false
      Modal.confirm({
        title: '已存在同名文件',
        content: (
          <Space orientation="vertical" size={8} style={{ display: 'flex' }}>
            <Typography.Text>{`「${filename}」已存在，是否覆盖？`}</Typography.Text>
            <Checkbox onChange={(event) => { skip = event.target.checked }}>不再提示</Checkbox>
          </Space>
        ),
        okText: '覆盖',
        cancelText: '取消',
        onOk: () => {
          if (skip) {
            localStorage.setItem(SKIP_OVERWRITE_KEY, 'true')
          }
          resolve(true)
        },
        onCancel: () => resolve(false),
      })
    })
  }
  /** 「加载脚本」= **选择脚本**（不是直接上传）：打开弹窗列出本场景当前引擎格式的脚本文件，或上传新的。 */
  function openJmxPicker() {
    setJmxChecked(scriptFiles.find((file) => file.active === 1)?.id ?? null)
    setJmxSearch('')
    setJmxScope('scene')
    setJmxPickerOpen(true)
  }
  /** 把某脚本设为当前脚本（弹窗确定与单脚本直载共用的一条路）。
   *  **parse-jmx 只属于 JMeter 管线**（S-217Ⓑ）：非 JMX 引擎没有元件树可解析——
   *  只启用 + 重载（正文/版本随 load 刷新）；jmx 引擎下与原行为逐字节一致。 */
  async function applyJmx(fileId: number, filename: string) {
    setBusy(true)
    try {
      const picked = scriptFiles.find((file) => file.id === fileId)
      if (picked && picked.active !== 1) {
        await http.post(`${base}/files/${fileId}/activate`, {})
      }
      if (scriptKind === 'JMX') {
        await http.post(`${base}/parse-jmx`, {})
        message.success(`已选择并解析：${filename}`)
      } else {
        message.success(`已选择脚本：${filename}`)
      }
      setJmxPickerOpen(false)
      await load()
    } catch (cause) {
      showError(cause)
    } finally {
      setBusy(false)
    }
  }

  /** 确定选择：把选中的脚本设为当前脚本（同一场景同时只有一个脚本生效） */
  async function confirmJmxPicker() {
    // 项目范围：先复制进本场景，再按本场景的文件启用
    if (jmxScope === 'project' && jmxChecked !== null
        && !scriptFiles.some((file) => file.id === jmxChecked)) {
      const copied = await http.post<{ id: number }>(`${base}/files/copy`, { fileId: jmxChecked })
      await load()
      setJmxChecked(copied?.id ?? null)
      return
    }
    const picked = scriptFiles.find((file) => file.id === jmxChecked)
    if (!picked) {
      message.warning(scriptKind === 'JMX' ? '请选择一个 JMX 脚本' : '请选择一个脚本')
      return
    }
    await applyJmx(picked.id, picked.filename)
  }
  /** 切换当前生效的脚本版本：回滚到旧版本（生成新版本），随后重新解析线程组 */
  async function activateScriptVersion(version: number) {
    const target = versions.find((item) => item.version === version)
    if (!target || version === activeVersion) {
      return
    }
    try {
      await http.post(`${base}/script/versions/${target.id}/restore`, {})
      message.success(`已切换到脚本 v${version}`)
      await parseJmx()
    } catch (cause) {
      showError(cause)
    }
  }
  /** 资源文件「移除」= **停用**（不删文件；真删除在「已存在的文件」弹窗里） */
  async function disableFile(fileId: number) {
    const keep = resourceFiles
      .filter((file) => file.enabled !== 0 && file.id !== fileId)
      .map((file) => file.id)
    try {
      await http.put(`${base}/files/state`, { enabledFileIds: keep })
      message.success('已移出列表（文件仍在，可从「加载文件」再加回）')
      await load()
    } catch (cause) {
      showError(cause)
    }
  }

  async function removeFile(fileId: number) {
    try {
      await http.del(`/api/v1/files/${fileId}`)
      message.success('文件已删除')
      await load()
    } catch (cause) {
      showError(cause)
    }
  }
  /** 下载资源文件：信封里是 Base64，前端解成 Blob 触发浏览器下载 */
  async function downloadFile(file: ScenarioFile) {
    try {
      const data = await http.get<{ filename: string; content: string }>(`/api/v1/files/${file.id}/content`)
      const bytes = Uint8Array.from(atob(data.content), (char) => char.charCodeAt(0))
      const url = URL.createObjectURL(new Blob([bytes]))
      const anchor = document.createElement('a')
      anchor.href = url
      anchor.download = data.filename || file.filename
      anchor.click()
      URL.revokeObjectURL(url)
    } catch (cause) {
      showError(cause)
    }
  }
  /** **在线编辑**（S-117）：拉内容（Base64 → 文本）填进编辑器 */
  async function openTextEditor(file: ScenarioFile) {
    setTextBusy(true)
    try {
      const data = await http.get<{ content: string }>(`/api/v1/files/${file.id}/content`)
      setTextValue(b64ToText(data.content ?? ''))
      setTextFile(file)
    } catch (cause) {
      showError(cause)
    } finally {
      setTextBusy(false)
    }
  }

  /** **保存在线编辑**：文本 → Base64 写回（PUT 与读口同路径） */
  async function saveTextEditor() {
    if (!textFile) {
      return
    }
    setTextBusy(true)
    try {
      await http.put(`/api/v1/files/${textFile.id}/content`, { content: textToB64(textValue) })
      message.success(`已保存 ${textFile.filename}`)
      setTextFile(null)
    } catch (cause) {
      showError(cause)
    } finally {
      setTextBusy(false)
    }
  }
  /** 拉「本项目全部文件」（切到项目范围时用） */
  const loadProjectFiles = useCallback(async () => {
    setProjectFiles((await http.get<ScenarioFile[]>('/api/v1/files').catch(() => [])) ?? [])
  }, [http])
  /** 打开「已存在的文件」对话框：默认勾上当前启用的文件 */
  function openPicker() {
    setPickerChecked(resourceFiles.filter((file) => file.enabled !== 0).map((file) => file.id))
    setPickerSearch('')
    setPickerPage(1)
    setPickerScope('scene')
    setPickerOpen(true)
  }
  /** 项目范围下，把不是本场景的勾选项复制进来；返回本场景的文件 id 列表 */
  async function copyIntoScenario(ids: number[]): Promise<number[]> {
    const local = new Set(files.map((file) => file.id))
    const result: number[] = ids.filter((id) => local.has(id))
    for (const id of ids) {
      if (local.has(id)) {
        continue
      }
      const copied = await http.post<{ id: number }>(`${base}/files/copy`, { fileId: id })
      if (copied?.id) {
        result.push(copied.id)
      }
    }
    return result
  }
  /** 确定：把勾选的文件置为启用、其余停用（接口只作用于本场景的文件） */
  async function saveFileState() {
    setBusy(true)
    try {
      // 项目范围：先把别场景的文件复制进来，再按本场景的 id 设置启用
      const localIds = pickerScope === 'project'
        ? await copyIntoScenario(pickerChecked)
        : pickerChecked
      await http.put(`${base}/files/state`, { enabledFileIds: localIds })
      message.success('已更新启用状态')
      setPickerOpen(false)
      await load()
    } catch (cause) {
      showError(cause)
    } finally {
      setBusy(false)
    }
  }

  /** 顶部工具栏「保存」：先填一个版本注释，再存为新版本（需求 28-2b） */
  function saveScriptWithNote() {
    let note = ''
    Modal.confirm({
      title: '保存脚本为新版本',
      icon: null,
      content: (
        <Input placeholder="版本注释（可选），如：调了线程组并发" allowClear
          onChange={(event) => { note = event.target.value }} />
      ),
      okText: '保存',
      cancelText: '取消',
      onOk: () => saveScriptContent(note.trim() || '编辑保存'),
    })
  }

  /** 顶部工具栏「另存」：把当前脚本存为一个**新的 .jmx 文件**，并设为当前脚本（需求 28-2b） */
  function saveScriptAs() {
    if (!content.trim()) {
      message.warning('脚本内容不能为空')
      return
    }
    let filename = currentScript?.filename ?? 'scenario.jmx'
    Modal.confirm({
      title: '另存脚本为新文件',
      icon: null,
      content: <Input defaultValue={filename} allowClear placeholder="新文件名，如 下单-v2.jmx"
        onChange={(event) => { filename = event.target.value }} />,
      okText: '另存',
      cancelText: '取消',
      onOk: async () => {
        if (!filename.trim()) {
          message.warning('文件名不能为空')
          return
        }
        try {
          await http.post(`${base}/script/save-as`, { filename: filename.trim(), content })
          message.success('已另存为新文件并设为当前脚本')
          await load()
        } catch (cause) {
          showError(cause)
          throw cause
        }
      },
    })
  }

  /** 顶部工具栏「重命名」：改**当前脚本文件**的文件名（同步最新版本的文件名，维持「当前脚本」标记） */
  function renameScriptFile() {
    if (!currentScript) {
      message.warning('当前没有脚本文件')
      return
    }
    let filename = currentScript.filename
    Modal.confirm({
      title: '重命名脚本文件',
      icon: null,
      content: <Input defaultValue={filename} allowClear
        onChange={(event) => { filename = event.target.value }} />,
      okText: '重命名',
      cancelText: '取消',
      onOk: async () => {
        if (!filename.trim()) {
          message.warning('文件名不能为空')
          return
        }
        try {
          await http.post(`${base}/files/${currentScript.id}/rename`, { filename: filename.trim() })
          message.success('已重命名')
          await load()
        } catch (cause) {
          showError(cause)
          throw cause
        }
      },
    })
  }

  return {
    files, setFiles, versions, setVersions, scriptFiles, currentScript, resourceFiles, pickerRows, latestVersion, activeVersion,
    pickerOpen, setPickerOpen, pickerSearch, setPickerSearch, pickerPage, setPickerPage, pickerChecked, setPickerChecked,
    jmxPickerOpen, setJmxPickerOpen, jmxSearch, setJmxSearch, jmxChecked, setJmxChecked, pickerScope, setPickerScope, jmxScope, setJmxScope,
    projectFiles, kind, setKind, textFile, setTextFile, textValue, setTextValue, textBusy,
    selectUploaded, uploadFile, confirmOverwrite, openJmxPicker, applyJmx, confirmJmxPicker, activateScriptVersion,
    disableFile, removeFile, downloadFile, openTextEditor, saveTextEditor, loadProjectFiles, openPicker, saveFileState,
    saveScriptWithNote, saveScriptAs, renameScriptFile,
  }
}

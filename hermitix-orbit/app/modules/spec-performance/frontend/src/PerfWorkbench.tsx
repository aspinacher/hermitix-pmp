import { useCallback, useEffect, useMemo, useState } from 'react'
import { Button, Empty, Typography, message, theme } from 'antd'
import { ArrowLeftOutlined, MoreOutlined, ReloadOutlined, SaveOutlined } from '@ant-design/icons'
import { CodeEditor, showError, Workbench } from '@hermitix-orbit/plugin-ui'
import type { PluginPageProps } from '@hermitix-orbit/plugin-ui'
import { createPerfWorkbenchAdapter } from './perfWorkbenchAdapter'
import type { WorkbenchFile, WorkbenchInstance } from '@hermitix-orbit/plugin-ui'

/**
 * 压测脚本工作台（S-98b W3，路由 `/perf/workbench/:id?`）：**第二域接入** Workbench 外壳。
 *
 * <p>左栏场景树（一级=场景，叶=scenario.jmx），右侧 Monaco(xml) 编辑。JMX 是落库可编辑源
 * （工作副本模型）：保存=PUT script；「提交版本」仍走既有脚本编辑页，不在此重复。
 * 契约：经 {@link createPerfWorkbenchAdapter} 的 WorkbenchAdapter 读写——第二域零骨架复制。</p>
 */
export default function PerfWorkbench({ http, hasPermission, navigate, params }: PluginPageProps) {
  const canManage = hasPermission('scenario:manage')
  const { token } = theme.useToken()
  const adapter = useMemo(() => createPerfWorkbenchAdapter({ http, canManage }), [http, canManage])

  const [instances, setInstances] = useState<WorkbenchInstance[]>([])
  const [instanceId, setInstanceId] = useState<number | null>(params?.id ? Number(params.id) : null)
  const [file, setFile] = useState<WorkbenchFile | null>(null)
  const [draft, setDraft] = useState('')
  const [dirty, setDirty] = useState(false)
  const [busy, setBusy] = useState(false)
  const [status, setStatus] = useState('就绪')

  /** 实例列表 + 深链直开第一个场景的文件。 */
  useEffect(() => {
    let alive = true
    ;(async () => {
      try {
        const rows = await adapter.listInstances()
        if (!alive) return
        setInstances(rows)
        const want = instanceId ?? rows[0]?.id ?? null
        if (want != null) {
          setInstanceId(Number(want))
          const { files } = await adapter.listFiles(want)
          if (alive && files[0]) setFile(files[0])
        }
      } catch (cause) { showError(cause) }
    })()
    return () => { alive = false }
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [])

  /** 切文件：读内容进草稿。 */
  useEffect(() => {
    if (!file || instanceId == null) return
    let alive = true
    ;(async () => {
      try {
        const text = await adapter.readFile(instanceId, file)
        if (!alive) return
        setDraft(text)
        setDirty(false)
      } catch (cause) { showError(cause) }
    })()
    return () => { alive = false }
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [file?.key])

  const save = useCallback(async () => {
    if (!file || instanceId == null || !dirty) return
    setBusy(true)
    setStatus('保存中…')
    try {
      await adapter.writeFile(instanceId, file, draft)
      setDirty(false)
      setStatus(`已保存 ${file.groupLabel}/${file.label}`)
      message.success('已保存')
    } catch (cause) {
      setStatus('保存失败')
      showError(cause)
    } finally {
      setBusy(false)
    }
  }, [adapter, file, instanceId, dirty, draft])

  const instance = instances.find((row) => row.id === instanceId) ?? null
  const tabs = file ? [{ key: file.key, label: file.label, dirty }] : []
  const statusLines = adapter.statusLines(instance)

  return (
    <Workbench
      header={
        <>
          <Typography.Text strong>压测脚本{instance ? ` · ${instance.name}` : ''}</Typography.Text>
          <Button size="small" icon={<ArrowLeftOutlined />} onClick={() => navigate('/perf/scenarios')}>返回列表</Button>
          <Button size="small" icon={<SaveOutlined />} disabled={!canManage || !dirty || busy} onClick={() => void save()}>保存{dirty ? ' •' : ''}</Button>
          <Button size="small" icon={<ReloadOutlined />} onClick={() => { if (file) setFile({ ...file }) }}>重载</Button>
          {adapter.actions(instance).map((act) => (
            <Button key={act.key} size="small" disabled={act.disabled} onClick={() => void act.run()}>
              {act.label}
            </Button>
          ))}
        </>
      }
      sidebar={
        <div style={{ width: 260, flexShrink: 0, height: '100%', overflowY: 'auto', padding: '8px 4px' }}>
          {instances.length === 0 ? <Empty description="暂无场景" image={Empty.PRESENTED_IMAGE_SIMPLE} /> : instances.map((row) => {
            const active = row.id === instanceId
            return (
              <div key={String(row.id)}
                onClick={() => { setInstanceId(Number(row.id)); adapter.listFiles(row.id).then((r) => setFile(r.files[0] ?? null)).catch(showError) }}
                style={{
                  display: 'flex', alignItems: 'center', gap: 6, cursor: 'pointer',
                  padding: '6px 10px', borderRadius: token.borderRadiusSM,
                  background: active ? token.colorPrimaryBg : 'transparent',
                  fontWeight: active ? 600 : 400, fontSize: 13,
                }}>
                {row.name}
              </div>
            )
          })}
        </div>
      }
      tabs={tabs}
      activeKey={file?.key ?? null}
      onSelectTab={() => undefined}
      onCloseTab={() => undefined}
      statusPanel={
        <div style={{ padding: '6px 12px', fontSize: 12, color: token.colorTextSecondary, display: 'flex', gap: 16 }}>
          {statusLines.map((line) => (
            <span key={line.label}>{line.label}：{line.value}</span>
          ))}
        </div>
      }
      editor={
        file && instanceId != null ? (
          <div style={{ flex: 1, minHeight: 0, display: 'flex', flexDirection: 'column' }}>
            <CodeEditor
              path={`${adapter.domain}:${file.key}`}
              language="xml"
              height="100%"
              value={draft}
              onChange={(value) => { setDraft(value ?? ''); setDirty((value ?? '') !== draft) }}
            />
          </div>
        ) : (
          <div style={{ flex: 1, display: 'flex', alignItems: 'center', justifyContent: 'center' }}>
            <Empty description="左侧选择场景" image={Empty.PRESENTED_IMAGE_SIMPLE} />
          </div>
        )
      }
      statusBar={
        <div style={{ padding: '4px 12px', fontSize: 12, color: token.colorTextSecondary, display: 'flex', gap: 16, alignItems: 'center' }}>
          <span>{status}</span>
          <span>{file ? `${file.groupLabel}/${file.label}` : '未打开文件'}</span>
          <span style={{ marginLeft: 'auto' }}>S-98b W3 · 压测工作台</span>
        </div>
      }
    />
  )
}

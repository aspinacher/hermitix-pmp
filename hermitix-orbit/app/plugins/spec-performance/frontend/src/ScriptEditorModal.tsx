import type { Dispatch, SetStateAction } from 'react'
import { ConfigProvider, Button, Checkbox, Dropdown, Empty, Input, Modal, Progress, Select, Space, Table, Tag, Tree, Typography, theme } from 'antd'
import { DownOutlined, FileTextOutlined, FunctionOutlined, PlayCircleOutlined, PlusOutlined, ReloadOutlined, UpOutlined } from '@ant-design/icons'
import JmxElementPanel from './JmxElementPanel'
import FunctionHelper from './FunctionHelper'
import { ScriptVersionHistory, filterDiagnostics } from './ScriptEditorOptions'
import type { ScriptVersionRow } from './ScriptEditorOptions'
import { snapshotText, statusColor } from './perfEditorUtils'
import { DEBUG_DONE, DebugStat, DiagnosticsTag, findNode, toEditorTreeData } from './scenarioModel'
import type { EditorTreeNode, ScenarioFile, ScriptVersion } from './scenarioModel'
import type { CheckItem } from './scenarioModel'
import type { useScriptEditor } from './useScriptEditor'

type Ed = ReturnType<typeof useScriptEditor>

/** JMeter 风格脚本编辑器及其四个伴随弹窗（版本历史 / 函数助手 / 元件重命名 / 脚本确认表）——
 * 纯展示件：状态与处理器经 ed（编辑器域）与页面 props 进入，本组件无自有状态。 */
export default function ScriptEditorModal({ ed, versions, activeVersion, currentScript, canManage, setJmxPickerOpen, saveScriptWithNote, saveScriptAs, renameScriptFile, descriptorOverrides }: {
  ed: Ed
  versions: ScriptVersion[]
  activeVersion: number | undefined
  currentScript: ScenarioFile | undefined
  canManage: boolean
  setJmxPickerOpen: Dispatch<SetStateAction<boolean>>
  saveScriptWithNote: () => void
  saveScriptAs: () => void
  renameScriptFile: () => void
  /** S-290 P1：sys_config 下发的元件描述符覆盖（类型 → Def），查看器优先按它渲染 */
  descriptorOverrides?: Record<string, unknown>
}) {
  const {
    editorOpen, setEditorOpen, editorTree, selectedPath, editorAttrs, setEditorAttrs, editorProps, editorDiagnostics,
    editorPrefs, editorDark, palette, expandedKeys, setExpandedKeys, versionHistoryOpen, setVersionHistoryOpen,
    treeWidth, resizing, setResizing, resizeStart, editorBusy, catalog, renameOpen, setRenameOpen,
    renamePath, renameValue, setRenameValue, checkOpen, setCheckOpen, checkItems, setCheckItems, checkBusy, saveChecklist,
    editorLog, setEditorLog, logOpen, setLogOpen, logLevel, setLogLevel, logHeight, logResizeRef, logResizing, setLogResizing,
    fnHelperOpen, setFnHelperOpen, debugRun, setDebugRun, setDebugReport, debugReport, logRank,
    addSubMenu, elementMenu, renderTreeTitle, refreshEditorTree, collectIds, selectElement, changeProp,
    restoreScriptVersion, stopDebug, runDebug, submitRename,
  } = ed
    // 查看脚本自动识别类型：按脚本文件名判定格式，非 .jmx 不亮元件树操作并给指引
    const isJmx = (currentScript?.filename ?? '').toLowerCase().endsWith('.jmx')
  return (<>
      <ConfigProvider theme={{ algorithm: editorDark ? theme.darkAlgorithm : theme.defaultAlgorithm }}>
      <Modal
        title={(
          <Space size={12} wrap>
            <span>脚本编辑器</span>
            {currentScript && <Tag color="blue">{currentScript.filename}</Tag>}
            <DiagnosticsTag items={filterDiagnostics(editorDiagnostics, editorPrefs.logLevel)} />
          </Space>
        )}
        open={editorOpen}
        onCancel={() => setEditorOpen(false)}
        width="100vw"
        style={{ top: 0, maxWidth: '100vw', padding: 0, margin: 0 }}
        styles={{
          header: { margin: 0, padding: '10px 16px' },
          body: {
            height: 'calc(100vh - 58px)', overflow: 'hidden', padding: 12,
            background: palette.canvas, color: editorDark ? '#e6e6e6' : undefined,
          },
        }}
        destroyOnHidden
        footer={null}
      >
        {/* 整块编辑器内**禁用浏览器右键菜单**——只保留 JMeter 风格的元件右键菜单（元件行上的 Dropdown） */}
        <div
          onContextMenu={(event) => event.preventDefault()}
          style={{ display: 'flex', flexDirection: 'column', gap: 8, height: '100%', minHeight: 0 }}
        >
          {/* 顶部工具栏：脚本级动作（保存 / 运行 / 日志级别 / 函数助手 / 切版本 / 换脚本 / 另存 / 重命名）+ 日志窗口开关 */}
          <div style={{ display: 'flex', alignItems: 'center', gap: 8, flexShrink: 0, flexWrap: 'wrap' }}>
            <Button type="primary" size="small" disabled={!canManage} onClick={saveScriptWithNote}>保存</Button>
            <Button size="small" type="primary" ghost icon={<PlayCircleOutlined />} disabled={!canManage}
              loading={editorBusy} onClick={() => void runDebug()}>调试</Button>
            <Space size={4} align="center">
              <Typography.Text style={{ fontSize: 12 }}>日志级别</Typography.Text>
              <Select size="small" style={{ width: 92 }} value={logLevel}
                onChange={(value) => setLogLevel(value as typeof logLevel)}
                options={[{ value: 'ERROR', label: 'ERROR' }, { value: 'WARN', label: 'WARN' }, { value: 'INFO', label: 'INFO' }]} />
            </Space>
            <Button size="small" icon={<FunctionOutlined />} onClick={() => setFnHelperOpen(true)}>函数助手</Button>
            <Button size="small" onClick={() => setVersionHistoryOpen(true)}>切版本</Button>
            <Button size="small" onClick={() => setJmxPickerOpen(true)}>换脚本</Button>
            <Button size="small" disabled={!canManage} onClick={saveScriptAs}>另存</Button>
            <Button size="small" disabled={!canManage} onClick={renameScriptFile}>重命名</Button>
            <span style={{ flex: 1 }} />
            <Button size="small" icon={<FileTextOutlined />} type={logOpen ? 'primary' : 'default'}
              onClick={() => setLogOpen((value) => !value)}>日志窗口</Button>
          </div>
          {/* 主体：元件树 | 分隔条 | 属性面板 */}
          <div style={{ display: 'flex', gap: 16, flex: 1, minHeight: 0 }}>
        {/* 左：元件树 */}
        <div style={{ width: treeWidth, flexShrink: 0, display: 'flex', flexDirection: 'column', minHeight: 0 }}>
          <div style={{ display: 'flex', alignItems: 'center', justifyContent: 'space-between', marginBottom: 8 }}>
            <Typography.Text strong>元件树</Typography.Text>
            {!isJmx && <Tag color="orange">非 JMX 脚本——元件树不适用，请在场景「脚本」页签代码编辑器中查看/编辑</Tag>}
            <Space size={6}>
              {isJmx && (<>
              <Button size="small" icon={<ReloadOutlined />} loading={editorBusy}
                onClick={() => void refreshEditorTree()}>刷新</Button>
              <Button size="small" onClick={() => setExpandedKeys(collectIds(editorTree))}>展开</Button>
              <Button size="small" onClick={() => setExpandedKeys([])}>折叠</Button>
              </>)}
              {canManage && (
                <Dropdown
                  disabled={!catalog.length}
                  menu={{ items: addSubMenu(
                    selectedPath ? findNode(editorTree, selectedPath)?.kind ?? null : 'PLAN',
                    selectedPath ?? '',
                  ) }}
                >
                  <Button size="small" icon={<PlusOutlined />} disabled={!catalog.length}>添加</Button>
                </Dropdown>
              )}
            </Space>
          </div>
          <div style={{
            flex: 1, minHeight: 0, overflow: 'auto', border: `1px solid ${palette.border}`,
            borderRadius: 8, padding: 8, background: palette.panel, fontSize: editorPrefs.fontSize,
          }}>
            {editorTree.length === 0 ? (
              <Empty image={Empty.PRESENTED_IMAGE_SIMPLE} description="还没有脚本——先「加载脚本」" />
            ) : (
              <Tree
                treeData={toEditorTreeData(editorTree)}
                titleRender={(node) => renderTreeTitle(node as EditorTreeNode)}
                expandedKeys={expandedKeys}
                onExpand={(keys) => setExpandedKeys(keys.map(String))}
                blockNode
                selectable
                selectedKeys={selectedPath ? [selectedPath] : []}
                onSelect={(keys) => selectElement(String(keys[0] ?? ''))}
              />
            )}
          </div>
          <Typography.Text type="secondary" style={{ fontSize: 12, marginTop: 6 }}>
            右键元件：**添加**（按元件类别，与 JMeter 一致的菜单）· 插入上级 · 复制 / 粘贴 / 复制副本 · 移除 ·
            上移 / 下移 · 启用 / 禁用 · 重命名
          </Typography.Text>
        </div>

        {/* 分隔条：拖拽调「元件树」/「属性面板」的宽度（需求 28-2b） */}
        <div
          onMouseDown={(event) => {
            resizeStart.current = { x: event.clientX, width: treeWidth }
            setResizing(true)
          }}
          title="拖动调整宽度"
          style={{
            width: 6, flexShrink: 0, cursor: 'col-resize', alignSelf: 'stretch', marginInline: -6,
            borderRadius: 3, background: resizing ? palette.border : 'transparent',
            transition: 'background .15s',
          }}
        />

        {/* 右：选中元件的属性 */}
        <div style={{
          flex: 1, minWidth: 0, minHeight: 0, overflow: 'auto',
          border: `1px solid ${palette.border}`, borderRadius: 8, padding: 16, background: palette.panel,
          fontSize: editorPrefs.fontSize,
        }}>
          {!selectedPath ? (
            <Empty image={Empty.PRESENTED_IMAGE_SIMPLE}
              description="左侧选一个元件，右边改它的属性；右键元件可添加 / 移除 / 上移下移（改动存成新版本）" />
          ) : (
            <Space orientation="vertical" size={8} style={{ display: 'flex' }}>
              <Typography.Text type="secondary" style={{ fontSize: 12, fontFamily: 'monospace' }}>
                地址 {selectedPath}
              </Typography.Text>
              {/* JMeter 风格的元件面板：按元件类型渲染 JMeter 那套带标签的表单（未知类型退回原始属性表） */}
              <JmxElementPanel
                node={findNode(editorTree, selectedPath) ?? { type: '', name: '' }}
                attrs={editorAttrs}
                onAttr={(name, value) => setEditorAttrs((prev) => ({ ...prev, [name]: value }))}
                props={editorProps}
                onProp={changeProp}
                canManage={canManage}
                fontSize={editorPrefs.fontSize}
                overrides={descriptorOverrides}
              />
            </Space>
          )}
        </div>
          </div>

          {/* 调试结果：脚本编辑器「调试」跑出来的**实时结果**——状态 / 进度 / 取样器 / 错误 */}
          {debugRun && (
            <div style={{
              flexShrink: 0, border: `1px solid ${palette.border}`, borderRadius: 8, padding: '8px 10px',
              background: palette.panel, maxHeight: 280, overflow: 'auto',
            }}>
              <div style={{ display: 'flex', alignItems: 'center', gap: 8, marginBottom: 6 }}>
                <Typography.Text strong style={{ fontSize: 12 }}>调试结果</Typography.Text>
                <Tag color={statusColor(debugRun.status)}>{debugRun.status}</Tag>
                <Typography.Text type="secondary" style={{ fontSize: 12 }}>#{debugRun.id}</Typography.Text>
                {(debugRun.status === 'RUNNING' || debugRun.status === 'PENDING') && (
                  <Button size="small" danger onClick={() => void stopDebug()}>停止</Button>
                )}
                <span style={{ flex: 1 }} />
                <Button size="small" type="text" onClick={() => { setDebugRun(null); setDebugReport(null) }}>关闭</Button>
              </div>
              {(debugRun.status === 'RUNNING' || debugRun.status === 'PENDING') && (
                <Space size={12} align="center" style={{ display: 'flex' }}>
                  <Progress percent={debugRun.progressPct ?? 0} size="small" style={{ width: 240, marginBottom: 0 }} />
                  <Typography.Text type="secondary" style={{ fontSize: 12 }}>
                    {debugRun.status === 'PENDING' ? '等待执行机领取…（执行机在线即会跑）' : snapshotText(debugRun.snapshot)}
                  </Typography.Text>
                </Space>
              )}
              {DEBUG_DONE.includes(debugRun.status) && (
                <Space orientation="vertical" size={8} style={{ display: 'flex' }}>
                  <Space size={20} wrap>
                    <DebugStat label="样本" value={debugRun.totalSamples ?? 0} />
                    <DebugStat label="错误率" value={`${(Number(debugRun.errorRate ?? 0) * 100).toFixed(2)}%`} />
                    <DebugStat label="平均响应" value={`${Math.round(Number(debugRun.avgRt ?? 0))} ms`} />
                    <DebugStat label="TPS" value={Number(debugRun.avgTps ?? 0).toFixed(1)} />
                  </Space>
                  {debugReport === null ? (
                    <Typography.Text type="secondary" style={{ fontSize: 12 }}>正在取报告…</Typography.Text>
                  ) : debugReport.samplers.length === 0 ? (
                    <Typography.Text type="secondary" style={{ fontSize: 12 }}>没有取样器明细</Typography.Text>
                  ) : (
                    <Table size="small" rowKey="id" pagination={false} dataSource={debugReport.samplers}
                      columns={[
                        { title: '取样器', dataIndex: 'label' },
                        { title: '样本', dataIndex: 'samples', width: 80, align: 'right' },
                        { title: '失败', dataIndex: 'failures', width: 70, align: 'right' },
                        { title: '平均(ms)', dataIndex: 'avgRt', width: 90, align: 'right',
                          render: (value?: number) => Math.round(Number(value ?? 0)) },
                        { title: 'P95(ms)', dataIndex: 'p95Rt', width: 90, align: 'right',
                          render: (value?: number) => Math.round(Number(value ?? 0)) },
                      ]} />
                  )}
                  {debugReport !== null && debugReport.errors.length > 0 && (
                    <Table size="small" rowKey="id" pagination={false} dataSource={debugReport.errors}
                      columns={[
                        { title: '取样器', dataIndex: 'sampler', width: 220 },
                        { title: '错误', dataIndex: 'message' },
                        { title: '次数', dataIndex: 'count', width: 70, align: 'right' },
                      ]} />
                  )}
                </Space>
              )}
            </div>
          )}

          {/* 底部**运行日志窗口**（对应 JMeter 的日志面板）：可展开 / 收起，按「日志级别」过滤 */}
          <div style={{
            flexShrink: 0, border: `1px solid ${palette.border}`, borderRadius: 8,
            background: palette.panel, overflow: 'hidden',
          }}>
            {/* 拖这条上边缘可调日志窗口高度（往上拖变高） */}
            <div
              onMouseDown={(event) => {
                logResizeRef.current = { y: event.clientY, height: logHeight }
                setLogResizing(true)
              }}
              title="拖动调整日志窗口高度"
              style={{
                height: 6, cursor: 'row-resize',
                background: logResizing ? palette.border : 'transparent', transition: 'background .15s',
              }}
            />
            <div style={{ display: 'flex', alignItems: 'center', justifyContent: 'space-between', padding: '4px 10px' }}>
              <Space size={8}>
                <Typography.Text strong style={{ fontSize: 12 }}>运行日志</Typography.Text>
                <Typography.Text type="secondary" style={{ fontSize: 12 }}>
                  {editorLog.filter((line) => logRank(line.level) >= logRank(logLevel)).length} 条
                </Typography.Text>
              </Space>
              <Space size={6}>
                <Button size="small" type="text" onClick={() => setEditorLog([])}>清除</Button>
                <Button size="small" type="text" icon={logOpen ? <DownOutlined /> : <UpOutlined />}
                  onClick={() => setLogOpen((value) => !value)}>{logOpen ? '收起' : '展开'}</Button>
              </Space>
            </div>
            {logOpen && (
              <div style={{
                height: logHeight, overflow: 'auto', borderTop: `1px solid ${palette.border}`,
                padding: '6px 10px', fontFamily: 'monospace', fontSize: 12,
              }}>
                {editorLog.filter((line) => logRank(line.level) >= logRank(logLevel)).length === 0 ? (
                  <Typography.Text type="secondary" style={{ fontSize: 12 }}>
                    （暂无日志——运行 / 校验 / 结构操作时会写到这里）
                  </Typography.Text>
                ) : (
                  editorLog.filter((line) => logRank(line.level) >= logRank(logLevel)).map((line, index) => (
                    <div key={index}
                      style={{ color: line.level === 'ERROR' ? '#ff4d4f' : line.level === 'WARN' ? '#faad14' : undefined }}>
                      {line.time} [{line.level}] {line.text}
                    </div>
                  ))
                )}
              </div>
            )}
          </div>
        </div>
      </Modal>

      {/* 「日志查看」= 脚本版本历史（每次结构调整 / 属性保存一版，可回滚） */}
      <ScriptVersionHistory
        open={versionHistoryOpen}
        versions={versions as ScriptVersionRow[]}
        current={activeVersion}
        onClose={() => setVersionHistoryOpen(false)}
        onRestore={restoreScriptVersion}
      />

      {/* 函数助手（对应 JMeter 的「函数助手」）：生成 ${__fn(...)} 并复制 / 插入到选中元件的文本属性 */}
      <FunctionHelper
        open={fnHelperOpen}
        onClose={() => setFnHelperOpen(false)}
        targets={editorProps.filter((prop) => prop.tag === 'stringProp').map((prop) => ({ name: prop.name, label: prop.name }))}
        onInsert={(name, text) => {
          const prop = editorProps.find((item) => item.name === name)
          if (prop) {
            changeProp(prop.tag, prop.name, `${prop.value ?? ''}${text}`)
          }
        }}
      />
      </ConfigProvider>

      {/* 右键「重命名」：改元件的 testname */}
      <Modal
        title="重命名元件"
        open={renameOpen}
        onCancel={() => setRenameOpen(false)}
        onOk={() => void submitRename()}
        okText="保存"
        destroyOnHidden
      >
        <Input
          autoFocus
          value={renameValue}
          onChange={(event) => setRenameValue(event.target.value)}
          onPressEnter={() => void submitRename()}
          placeholder="元件名称"
        />
      </Modal>

      {/* 脚本确认表（需求 29-9）：解析 JMX 产出确认项 + 人工复核 */}
      <Modal
        title="脚本确认表"
        open={checkOpen}
        onCancel={() => setCheckOpen(false)}
        width={960}
        footer={(
          <Space>
            <Button onClick={() => setCheckOpen(false)}>关闭</Button>
            <Button type="primary" disabled={!canManage} loading={checkBusy}
              onClick={() => void saveChecklist()}>保存复核</Button>
          </Space>
        )}
        destroyOnHidden
      >
        <Typography.Text type="secondary" style={{ fontSize: 12 }}>
          自动判定只是**提示**（按脚本里检出的元件）；最终以**人工复核**为准——复核过则用复核值。
        </Typography.Text>
        <Table
          rowKey="key" size="small" style={{ marginTop: 8 }} dataSource={checkItems} pagination={false}
          columns={[
            { title: '确认项', dataIndex: 'label', width: 150 },
            { title: '说明', dataIndex: 'desc', width: 180, render: (value?: string) => value || '—' },
            {
              title: '自动判定', dataIndex: 'autoSatisfied', width: 90,
              render: (value: boolean) => (value ? <Tag color="green">检出</Tag> : <Tag>未检出</Tag>),
            },
            { title: '证据', dataIndex: 'evidence', render: (value?: string[]) => (value && value.length ? value.join('、') : '—') },
            {
              title: '复核', dataIndex: 'satisfied', width: 70,
              render: (value: boolean, row: CheckItem) => (
                <Checkbox checked={value} disabled={!canManage}
                  onChange={(event) => setCheckItems((prev) => prev.map((item) =>
                    item.key === row.key ? { ...item, satisfied: event.target.checked } : item))} />
              ),
            },
            {
              title: '备注', dataIndex: 'note', width: 220,
              render: (value: string | undefined, row: CheckItem) => (
                <Input size="small" value={value} disabled={!canManage} placeholder="复核意见"
                  onChange={(event) => setCheckItems((prev) => prev.map((item) =>
                    item.key === row.key ? { ...item, note: event.target.value } : item))} />
              ),
            },
          ]}
        />
      </Modal>
  </>)
}

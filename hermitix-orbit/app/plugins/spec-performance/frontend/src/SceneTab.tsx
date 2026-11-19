import type { Dispatch, SetStateAction } from 'react'
import { Button, Divider, Input, InputNumber, Select, Space, Switch, Table, Tag, Tooltip, Typography } from 'antd'
import { CodeEditor, } from '@hermitix-orbit/plugin-ui'
import { DownloadOutlined, PlusOutlined } from '@ant-design/icons'
import { editorPalette } from './ScriptEditorOptions'
import { isEditableText } from './perfEditorUtils'
import { KIND_LABEL } from './scenarioModel'
import type { CsvDataSet, ScenarioFile, ThreadGroup } from './scenarioModel'
import type { EngineMeta } from './ScriptDetect'
import type { useScenarioFiles } from './useScenarioFiles'
import type { useScriptEditor } from './useScriptEditor'

type Files = ReturnType<typeof useScenarioFiles>
type Palette = ReturnType<typeof editorPalette>

/** 「脚本管理」页签（S-217Ⓑ 前置拆分）：纯展示件——非 JMX 走代码编辑器 + 手工测试单元表，
 * JMX 走脚本条 / 版本切换 / 资源文件表；状态与处理器全部经 props 进入。 */
export default function SceneTab({ sf, scriptFormat, engineId, engineMeta, content, setContent, scenarioId, palette, busy, canManage, groups, addTestUnit, renameTestUnit, updateTestUnit, removeTestUnit, openScriptEditor, openChecklist, checkBusy, csvOf, updateCsv }: {
  sf: Files
  scriptFormat: string
  engineId: string
  engineMeta: EngineMeta | undefined
  content: string
  setContent: Dispatch<SetStateAction<string>>
  scenarioId: number
  palette: Palette
  busy: boolean
  canManage: boolean
  groups: ThreadGroup[]
  addTestUnit: () => void
  renameTestUnit: (row: ThreadGroup, name: string) => void
  updateTestUnit: (row: ThreadGroup, patch: Partial<ThreadGroup>) => void
  removeTestUnit: (row: ThreadGroup) => void
  openScriptEditor: () => Promise<void>
  openChecklist: () => Promise<void>
  checkBusy: boolean
  csvOf: (fileId: number) => CsvDataSet | undefined
  updateCsv: (fileId: number, patch: Partial<CsvDataSet>) => void
}) {
  const { versions, activeVersion, currentScript, resourceFiles, activateScriptVersion, openJmxPicker, openPicker, openTextEditor, downloadFile, disableFile } = sf
  return scriptFormat !== 'jmx' ? (
              // S-64b：非 JMX 格式——脚本用**代码编辑器**（Monaco）；JMX 元件树/线程组对它不适用
              <Space orientation="vertical" size={8} style={{ display: 'flex' }}>
                <Space wrap>
                  <Tag color="purple">{engineId}</Tag>
                  {/* S-217Ⓑ：非 JMX 引擎也要能从文件列表选 / 上传脚本——弹窗按引擎格式出 kind 与后缀 */}
                  {canManage && (
                    <Button icon={<PlusOutlined />} loading={busy} onClick={() => void openJmxPicker()}>加载脚本</Button>
                  )}
                  <Typography.Text type="secondary">
                    非 JMX 格式：脚本用下方代码编辑器编辑，点顶部「保存」落版本；压力参数见「压力配置」页签
                  </Typography.Text>
                </Space>
                <CodeEditor
                  value={content}
                  onChange={setContent}
                  language={engineMeta?.language ?? 'plaintext'}
                  path={`scenario-${scenarioId}.${engineMeta?.ext ?? 'txt'}`}
                  height={520}
                  readOnly={!canManage}
                />
                {/* **测试单元**（S-217）：非 JMX 引擎**没有元件树**，故单元只能**手工定义**。
                 *
                 * <p>**为什么这一段必须有**：JMX 脚本的单元是「解析元件树」带出来的（线程组），
                 * 非 JMX 引擎（k6 之类）**没有那棵树** → 场景编排里那行「测试单元」**永远是空的**，
                 * 用户只能自己加出 `单元1` 这种**自动名**、没有默认值。
                 * 这里给出**脚本级**的定义处：名字 + 线程数 + 加载时长 + 持续时间——
                 * 场景编排加载脚本时就能**带出这些默认值**。</p>
                 *
                 * <p>与 JMX 的关系：**不冲突**——JMX 引擎解析出来的单元照样在这里列着，
                 * 只是它们由解析产生、这里只做展示与微调。</p> */}
                <div style={{ border: `1px solid ${palette.border}`, borderRadius: 8, padding: 12 }}>
                  <Space direction="vertical" size={8} style={{ width: '100%' }}>
                    <Space wrap>
                      <Typography.Text strong>测试单元</Typography.Text>
                      <Typography.Text type="secondary" style={{ fontSize: 12 }}>
                        这个脚本要跑几组、各多少并发（场景编排里按它带出默认值）
                      </Typography.Text>
                      {canManage && (
                        <Button size="small" icon={<PlusOutlined />} loading={busy}
                          onClick={() => void addTestUnit()}>新增单元</Button>
                      )}
                    </Space>
                    {groups.length === 0 ? (
                      <Typography.Text type="secondary">
                        还没有测试单元——点「新增单元」加一组（非 JMX 引擎不会自动解析出单元）
                      </Typography.Text>
                    ) : (
                      <Table<ThreadGroup>
                        size="small"
                        pagination={false}
                        rowKey="id"
                        dataSource={groups}
                        columns={[
                          {
                            title: '单元名', dataIndex: 'name', width: 200,
                            render: (value: string, row: ThreadGroup) => (
                              canManage
                                ? <Input size="small" value={value}
                                    onChange={(event) => void renameTestUnit(row, event.target.value)} />
                                : value
                            ),
                          },
                          {
                            title: '并发用户数', dataIndex: 'numThreads', width: 120,
                            render: (value: number | undefined, row: ThreadGroup) => (
                              <InputNumber size="small" min={1} value={value} disabled={!canManage}
                                onChange={(next) => void updateTestUnit(row, { numThreads: next ?? undefined })} />
                            ),
                          },
                          {
                            title: '加载时长(秒)', dataIndex: 'rampUpSec', width: 120,
                            render: (value: number | undefined, row: ThreadGroup) => (
                              <InputNumber size="small" min={0} value={value} disabled={!canManage}
                                onChange={(next) => void updateTestUnit(row, { rampUpSec: next ?? undefined })} />
                            ),
                          },
                          {
                            title: '持续时间(秒)', dataIndex: 'durationSec', width: 120,
                            render: (value: number | undefined, row: ThreadGroup) => (
                              <InputNumber size="small" min={0} value={value} disabled={!canManage}
                                onChange={(next) => void updateTestUnit(row, { durationSec: next ?? undefined })} />
                            ),
                          },
                          ...(canManage ? [{
                            title: '', key: 'ops', width: 60,
                            render: (_: unknown, row: ThreadGroup) => (
                              <Button type="link" danger size="small"
                                onClick={() => void removeTestUnit(row)}>删除</Button>
                            ),
                          }] : []),
                        ]}
                      />
                    )}
                  </Space>
                </div>
              </Space>
            ) : (
              <Space orientation="vertical" size={12} style={{ display: 'flex' }}>
                <Space wrap>
                  <Typography.Text strong>脚本</Typography.Text>
                  {currentScript && <Tag color="blue">当前脚本：{currentScript.filename}</Tag>}
                </Space>
                <Space wrap>
                  {canManage && (
                    <Button icon={<PlusOutlined />} loading={busy} onClick={() => void openJmxPicker()}>加载脚本</Button>
                  )}
                  <Space size={6}>
                    <Typography.Text type="secondary">脚本版本</Typography.Text>
                    <Select
                      style={{ width: 280 }}
                      value={activeVersion}
                      disabled={!canManage || versions.length === 0}
                      placeholder="还没有版本"
                      options={versions.map((item) => ({
                        value: item.version,
                        label: `v${item.version}${item.createTime ? ` · ${item.createTime}` : ''}${item.note ? ` · ${item.note}` : ''}`,
                      }))}
                      onChange={(version: number) => void activateScriptVersion(version)}
                    />
                  </Space>
                  <Divider type="vertical" />
                  <Button onClick={() => void openScriptEditor()} loading={busy}>查看脚本</Button>
                  <Button onClick={() => void openChecklist()} loading={checkBusy}>脚本确认表</Button>
                </Space>

                <Divider style={{ margin: '4px 0' }} />
                <Space wrap>
                  <Typography.Text strong>资源文件</Typography.Text>
                  {canManage && <Button icon={<PlusOutlined />} onClick={openPicker}>加载文件</Button>}
                </Space>
                <Typography.Text type="secondary" style={{ fontSize: 12 }}>
                  参数化文件（.csv / .txt）可以在行内设置「CSV 分割」与「包含表头」；也可以上传 .zip 压缩包，
                  包里每个 .csv / .txt 会自动解出来各成一条（同样能各自配分割 / 表头）；上传时按类型校验文件后缀
                </Typography.Text>
                {resourceFiles.length === 0 ? (
                  <Typography.Text type="secondary">还没有资源文件——点「加载文件」从本场景的文件里挑选</Typography.Text>
                ) : (
                  <Table
                    rowKey="id"
                    size="small"
                    dataSource={resourceFiles}
                    pagination={false}
                    columns={[
                      { title: '文件名', dataIndex: 'filename', width: 220, ellipsis: true },
                      { title: '类型', dataIndex: 'kind', width: 110, render: (v: string) => KIND_LABEL[v] ?? v },
                      {
                        title: '大小', dataIndex: 'size', width: 100, align: 'right' as const,
                        render: (v?: number) => (v ? `${(v / 1024).toFixed(2)} KB` : '—'),
                      },
                      { title: '上传时间', dataIndex: 'createTime', width: 165, render: (v?: string) => v || '—' },
                      {
                        title: '状态', key: 'enabled', width: 90,
                        render: (_: unknown, row: ScenarioFile) => (row.enabled === 0
                          ? <Tag>已停用</Tag>
                          : <Tag color="green">启用</Tag>),
                      },
                      {
                        title: 'CSV 分割', key: 'split', width: 110,
                        render: (_: unknown, row: ScenarioFile) => {
                          const csv = csvOf(row.id)
                          return csv ? (
                            <Switch
                              checked={csv.split}
                              disabled={!canManage}
                              onChange={(checked) => updateCsv(row.id, { split: checked, filename: row.filename })}
                            />
                          ) : <Typography.Text type="secondary">—</Typography.Text>
                        },
                      },
                      {
                        title: '包含表头', key: 'includeHeader', width: 110,
                        render: (_: unknown, row: ScenarioFile) => {
                          const csv = csvOf(row.id)
                          return csv ? (
                            <Switch
                              checked={csv.includeHeader}
                              disabled={!canManage}
                              onChange={(checked) => updateCsv(row.id, { includeHeader: checked, filename: row.filename })}
                            />
                          ) : <Typography.Text type="secondary">—</Typography.Text>
                        },
                      },
                      {
                        title: '操作', key: 'actions', width: 170,
                        render: (_: unknown, row: ScenarioFile) => (
                          <Space size={4}>
                            {canManage && isEditableText(row) && (
                              <Tooltip title="在线编辑（文本文件，S-117）">
                                <Button type="link" onClick={() => void openTextEditor(row)}>编辑</Button>
                              </Tooltip>
                            )}
                            <Tooltip title="下载">
                              <Button type="link" icon={<DownloadOutlined />} onClick={() => void downloadFile(row)} />
                            </Tooltip>
                            {canManage && (
                              <Tooltip title="移出列表（停用，不删文件）">
                                <Button type="link" onClick={() => void disableFile(row.id)}>移除</Button>
                              </Tooltip>
                            )}
                          </Space>
                        ),
                      },
                    ]}
                  />
                )}
              </Space>
  )
}

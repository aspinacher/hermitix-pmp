import { Fragment } from 'react'
import type { ComponentProps, Dispatch, SetStateAction } from 'react'
import { Button, Checkbox, Divider, Input, InputNumber, Select, Space, Switch, Table, Tooltip, Typography } from 'antd'
import { DeleteOutlined, PlusOutlined } from '@ant-design/icons'
import { showError } from '@hermitix-orbit/plugin-ui'
import type { PluginPageProps } from '@hermitix-orbit/plugin-ui'
import CapabilityOverride from './CapabilityOverride'
import type { AdvancedSettings } from './CapabilityOverride'
import type { EngineMeta } from './ScriptDetect'
import type { DomainBinding, Variable } from './scenarioModel'
import ScenarioEnvVars from './ScenarioEnvVars'
import ListenerWhitelist from './ListenerWhitelist'
import EngineVersionPicker from './EngineVersionPicker'
import { LOG_LEVEL_OPTIONS, RESULT_ENDPOINT_PLACEHOLDER, VARIABLE_SECTIONS } from './scenarioModel'
import type { useAdvancedConfig } from './useAdvancedConfig'

type Advanced = ReturnType<typeof useAdvancedConfig>

/** 高级配置页签（S-217Ⓑ 前置拆分）：纯展示件——状态与处理器全部经 props 进入，本组件无自有状态。 */
export default function AdvancedTab({ advanced, http, scenarioId, resourceFiles, canManage, engineId, engineMeta, caps, capOverrideCtx, listenerWhitelist, defaultWhitelist, setListenerWhitelist, saveWhitelist, enginePacks, jmeterVersions, jdkVersions }: {
  advanced: Advanced
  http: PluginPageProps['http']
  scenarioId: number
  /** S-108 余·配置文件区：场景资源文件清单（复用 S-117 机制；勾选即 settings.configFileIds） */
  resourceFiles: { id: number; filename?: string; enabled?: number }[]
  canManage: boolean
  engineId: string
  engineMeta: EngineMeta | undefined
  caps: Set<string>
  capOverrideCtx: ComponentProps<typeof CapabilityOverride>
  listenerWhitelist: string
  defaultWhitelist: string
  setListenerWhitelist: Dispatch<SetStateAction<string>>
  saveWhitelist: () => void
  enginePacks: { id: number; engineCode: string; version: string }[]
  jmeterVersions: string[]
  jdkVersions: string[]
}) {
  const { settings, setSettings, domains, setDomains, variables, addVariable, updateVariable, removeVariable, resultSink, setResultSink, engine, setEngine, addDomain, updateDomain } = advanced
  const hasCap = (code: string) => caps.has(code)
  return (
              <Space orientation="vertical" size={12} style={{ display: 'flex' }}>
                {/* S-108：高级配置**按引擎声明的能力**（`perf.engines` 第 6 段）显隐各块——不再写死
                    `scriptFormat === 'jmx'`。通用块（超时/响应码、日志级别、参数化文件）恒显示。 */}
                {engineMeta && caps.size === 0 && (
                  <Typography.Text type="secondary">
                    当前引擎「{engineMeta.name ?? engineId}」未声明高级配置能力——只显示通用项（超时与响应码、
                    日志级别、参数化文件）。要开放更多块，在该引擎的清单行第 6 段声明能力码（基础配置 › perf.engines）。
                  </Typography.Text>
                )}
                {/* **能力块覆盖**（S-234 P4 / S-229 ②）：场景自己决定显哪些高级块。 */}
                <CapabilityOverride {...capOverrideCtx} />
                {/* 环境变量：**通用块**（引擎无关）——压测时注入执行机进程 env */}
                <ScenarioEnvVars http={http} scenarioId={scenarioId} canManage={canManage} />

                {/* 监听器白名单：能力 `listeners`（JMeter 特有） */}
                {hasCap('listeners') && (
                <ListenerWhitelist
                  value={listenerWhitelist}
                  defaultValue={defaultWhitelist}
                  canManage={canManage}
                  onChange={setListenerWhitelist}
                  onSave={() => void saveWhitelist()}
                />
                )}

                {/* 执行引擎版本（能力 `engineVersion`）：指定 JMeter / JDK 安装目录名即走外部进程引擎 */}
                {hasCap('engineVersion') && (
                <EngineVersionPicker
                  value={engine}
                  onChange={setEngine}
                  packs={enginePacks}
                  jmeterVersions={jmeterVersions}
                  jdkVersions={jdkVersions}
                  disabled={!canManage}
                />
                )}

                {/* 结果输出（能力 `sink`）：后端监听器实时写库 */}
                {hasCap('sink') && (<>
                <Divider style={{ margin: '4px 0' }}>结果输出（后端监听器）</Divider>
                <Space wrap size={16} align="center">
                  <Space size={6}>
                    <Typography.Text>启用</Typography.Text>
                    <Switch checked={resultSink.enabled} disabled={!canManage}
                      onChange={(value) => setResultSink((prev) => ({ ...prev, enabled: value }))} />
                  </Space>
                  <Space size={6}>
                    <Typography.Text>数据源</Typography.Text>
                    <Select style={{ width: 132 }} disabled={!canManage || !resultSink.enabled}
                      value={resultSink.sinkType}
                      onChange={(value) => setResultSink((prev) => ({ ...prev, sinkType: value }))}
                      options={[{ value: 'MYSQL', label: 'MySQL' },
                        { value: 'INFLUXDB', label: 'InfluxDB' },
                        { value: 'KAFKA', label: 'Kafka' }, { value: 'RABBITMQ', label: 'RabbitMQ' },
                        { value: 'MQ', label: 'MQ / HTTP' }]} />
                  </Space>
                  <Space size={6}>
                    <Typography.Text>地址</Typography.Text>
                    <Input style={{ width: 300 }} disabled={!canManage || !resultSink.enabled}
                      placeholder={RESULT_ENDPOINT_PLACEHOLDER[resultSink.sinkType]}
                      value={resultSink.endpoint}
                      onChange={(event) => setResultSink((prev) => ({ ...prev, endpoint: event.target.value }))} />
                  </Space>
                  {resultSink.sinkType !== 'MYSQL' && (
                    <Space size={6}>
                      <Typography.Text>{resultSink.sinkType === 'INFLUXDB' ? '库名'
                        : resultSink.sinkType === 'RABBITMQ' ? '队列' : 'Topic'}</Typography.Text>
                      <Input style={{ width: 160 }} disabled={!canManage || !resultSink.enabled}
                        value={resultSink.target}
                        onChange={(event) => setResultSink((prev) => ({ ...prev, target: event.target.value }))} />
                    </Space>
                  )}
                </Space>
                <Space wrap size={16} align="center">
                  <Space size={6}>
                    <Typography.Text>账号</Typography.Text>
                    <Input style={{ width: 150 }} disabled={!canManage || !resultSink.enabled}
                      value={resultSink.username}
                      onChange={(event) => setResultSink((prev) => ({ ...prev, username: event.target.value }))} />
                  </Space>
                  <Space size={6}>
                    <Typography.Text>口令 / Token</Typography.Text>
                    {(resultSink.secretEnv ?? null) !== null ? (
                      <>
                        <Input style={{ width: 220 }} disabled={!canManage || !resultSink.enabled}
                          addonBefore="env" placeholder="环境变量名，如 PERF_SINK_SECRET"
                          value={resultSink.secretEnv ?? ''}
                          onChange={(event) => setResultSink((prev) => ({ ...prev, secretEnv: event.target.value }))} />
                        <Tooltip title="库中只存引用（env:名字），明文不落库">
                          <Button size="small" type="link" disabled={!canManage || !resultSink.enabled}
                            onClick={() => setResultSink((prev) => ({ ...prev, secretEnv: null, secret: '' }))}>
                            改为直接填写
                          </Button>
                        </Tooltip>
                      </>
                    ) : (
                      <>
                        <Input.Password style={{ width: 180 }} disabled={!canManage || !resultSink.enabled}
                          placeholder="不改则保留原值" value={resultSink.secret}
                          onChange={(event) => setResultSink((prev) => ({ ...prev, secret: event.target.value }))} />
                        <Tooltip title="口令不落库，改从部署环境（容器 env / K8s Secret）读取">
                          <Button size="small" type="link" disabled={!canManage || !resultSink.enabled}
                            onClick={() => setResultSink((prev) => ({ ...prev, secretEnv: '', secret: '' }))}>
                            用环境变量
                          </Button>
                        </Tooltip>
                      </>
                    )}
                  </Space>
                  <Space size={6}>
                    <Typography.Text>目标表</Typography.Text>
                    <Input style={{ width: 170 }} disabled={!canManage || !resultSink.enabled}
                      value={resultSink.table}
                      onChange={(event) => setResultSink((prev) => ({ ...prev, table: event.target.value }))} />
                  </Space>
                  <Space size={6}>
                    <Typography.Text>批量</Typography.Text>
                    <InputNumber min={1} max={10000} style={{ width: 110 }} disabled={!canManage || !resultSink.enabled}
                      value={resultSink.batchSize}
                      onChange={(value) => setResultSink((prev) => ({ ...prev, batchSize: value ?? 100 }))} />
                  </Space>
                </Space>
                <Space wrap size={8} align="center">
                  <Typography.Text>字段映射</Typography.Text>
                  <Input.TextArea autoSize={{ minRows: 3, maxRows: 8 }} style={{ width: 620 }} disabled={!canManage || !resultSink.enabled}
                    value={resultSink.columns}
                    onChange={(event) => setResultSink((prev) => ({ ...prev, columns: event.target.value }))} />
                </Space>
                <Typography.Text type="secondary" style={{ fontSize: 12 }}>
                  `逻辑名:目标列名` 逗号分隔 —— **目标表结构由此配置**（表要事先建好，执行机只写不建）。
                  可用逻辑名：time / label / elapsed / latency / connect / responseCode / success / thread /
                  group / bytes / sentBytes / url / failureMessage / executionId。
                  地址：MySQL 填 jdbc URL、InfluxDB 填 http 基址、Kafka 填 host:9092、
                  RabbitMQ 填 host:5672（或 amqp://…）、MQ 填接收 JSON 的 HTTP 地址。
                </Typography.Text>
                </>)}

                {/* 超时与响应码 */}
                <Space wrap size={16}>
                  <Space size={6}>
                    <Typography.Text>连接超时</Typography.Text>
                    <InputNumber min={0} style={{ width: 110 }} disabled={!canManage}
                      value={settings.connectTimeoutMs}
                      onChange={(value) => setSettings((prev) => ({ ...prev, connectTimeoutMs: value ?? undefined }))} />
                    <Typography.Text type="secondary">ms</Typography.Text>
                  </Space>
                  <Space size={6}>
                    <Typography.Text>响应超时</Typography.Text>
                    <InputNumber min={0} style={{ width: 110 }} disabled={!canManage}
                      value={settings.responseTimeoutMs}
                      onChange={(value) => setSettings((prev) => ({ ...prev, responseTimeoutMs: value ?? undefined }))} />
                    <Typography.Text type="secondary">ms</Typography.Text>
                  </Space>
                  <Space size={6}>
                    <Typography.Text>聚合时间（秒）</Typography.Text>
                    <InputNumber min={0} style={{ width: 120 }} disabled={!canManage}
                      value={settings.aggregateSec}
                      onChange={(value) => setSettings((prev) => ({ ...prev, aggregateSec: value ?? undefined }))} />
                  </Space>
                  <Space size={6}>
                    <Typography.Text>自定义响应码</Typography.Text>
                    <Input style={{ width: 160 }} disabled={!canManage} placeholder="如 301,302"
                      value={settings.responseCodes}
                      onChange={(event) => setSettings((prev) => ({ ...prev, responseCodes: event.target.value }))} />
                  </Space>
                  <Space size={6}>
                    <Typography.Text>日志级别</Typography.Text>
                    <Select style={{ width: 120 }} disabled={!canManage} options={LOG_LEVEL_OPTIONS}
                      value={settings.logLevel ?? 'ERROR'}
                      onChange={(value) => setSettings((prev) => ({ ...prev, logLevel: value }))} />
                    <Typography.Text type="secondary" style={{ fontSize: 12 }}>
                      执行机跑这次压测时的 JMeter 日志级别
                    </Typography.Text>
                  </Space>
                </Space>

                {/* S-108 余·通用块：命令行（引擎无关，原样透传执行机进程） */}
                <Space size={6} wrap>
                  <Typography.Text>命令行参数</Typography.Text>
                  <Input style={{ width: 420 }} disabled={!canManage}
                    placeholder="附加命令行，如 --quiet --log-level=info"
                    value={settings.commandLine ?? ''}
                    onChange={(event) => setSettings((prev) => ({ ...prev, commandLine: event.target.value }))} />
                  <Typography.Text type="secondary" style={{ fontSize: 12 }}>执行机跑这次压测时追加的进程参数</Typography.Text>
                </Space>

                {/* S-108 余·通用块：端口映射（宿主端口↔执行端口；执行语义随各引擎适配器） */}
                <Space size={6} wrap>
                  <Typography.Text>端口映射</Typography.Text>
                  <Typography.Text type="secondary" style={{ fontSize: 12 }}>宿主端口 ↔ 执行端口（逗号分隔，如 8080:80,9090:90）</Typography.Text>
                  <Input style={{ width: 260 }} disabled={!canManage}
                    placeholder="如 8080:80,9090:90"
                    value={(settings.portMappings ?? []).map((m) => `${m.host}:${m.target}`).join(',')}
                    onChange={(event) => setSettings((prev) => ({ ...prev, portMappings: event.target.value.trim() === '' ? [] : event.target.value.split(',').map((pair) => {
                      const [h, t] = pair.split(':').map((x) => parseInt(x.trim(), 10));
                      return { host: h, target: t };
                    }).filter((m) => Number.isFinite(m.host) && Number.isFinite(m.target)) }))} />
                </Space>

                {/* S-108 余·通用块：配置文件区——资源文件勾选为配置文件（复用 S-117 在线编辑机制；随 settings.configFileIds 往返） */}
                <Space orientation="vertical" size={8} style={{ display: 'flex' }}>
                  <Typography.Text>配置文件区</Typography.Text>
                  {resourceFiles.length === 0 ? (
                    <Typography.Text type="secondary" style={{ fontSize: 12 }}>
                      还没有资源文件——先在「脚本」页签上传，再回这里勾选为配置文件
                    </Typography.Text>
                  ) : (
                    <Space wrap size={12}>
                      {resourceFiles.map((f) => (
                        <Checkbox key={f.id} disabled={!canManage}
                          checked={(settings.configFileIds ?? []).includes(f.id)}
                          onChange={(e) => setSettings((prev) => {
                            const cur = prev.configFileIds ?? [];
                            const next = e.target.checked ? [...cur, f.id] : cur.filter((id) => id !== f.id);
                            return { ...prev, configFileIds: next };
                          })}>{f.filename ?? `文件#${f.id}`}</Checkbox>
                      ))}
                    </Space>
                  )}
                </Space>

                {/* 域名绑定（能力 `hosts`） */}
                {hasCap('hosts') && (<>
                <Divider style={{ margin: '4px 0' }}>域名绑定</Divider>
                {canManage && <Button icon={<PlusOutlined />} onClick={addDomain}>添加</Button>}
                {domains.length === 0 ? (
                  <Typography.Text type="secondary">暂无数据</Typography.Text>
                ) : (
                  <Table
                    rowKey={(row) => `domain-${row.domain}-${row.ip}`}
                    size="small"
                    dataSource={domains}
                    pagination={false}
                    columns={[
                      {
                        title: '域名', key: 'domain',
                        render: (_: unknown, row: DomainBinding, index: number) => (
                          <Input style={{ width: '100%' }} value={row.domain} disabled={!canManage}
                            onChange={(event) => updateDomain(index, { domain: event.target.value })} />
                        ),
                      },
                      {
                        title: 'IP地址', key: 'ip',
                        render: (_: unknown, row: DomainBinding, index: number) => (
                          <Input style={{ width: '100%' }} value={row.ip} disabled={!canManage}
                            onChange={(event) => updateDomain(index, { ip: event.target.value })} />
                        ),
                      },
                      {
                        title: '是否启用', key: 'enabled', width: 120,
                        render: (_: unknown, row: DomainBinding, index: number) => (
                          <Switch checked={row.enabled} disabled={!canManage}
                            onChange={(checked) => updateDomain(index, { enabled: checked })} />
                        ),
                      },
                      {
                        title: '操作', key: 'actions', width: 80,
                        render: (_: unknown, __: DomainBinding, index: number) => (canManage && (
                          <Button type="link" danger icon={<DeleteOutlined />}
                            onClick={() => setDomains((prev) => prev.filter((_, i) => i !== index))} />
                        )),
                      },
                    ]}
                  />
                )}
                </>)}

                {/* 变量（能力 `variables`）：自定义 / Properties / System Properties */}
                {hasCap('variables') && (<>
                {VARIABLE_SECTIONS.map((section) => (
                  <Fragment key={section.kind}>
                    <Divider style={{ margin: '4px 0' }}>{section.label}</Divider>
                    {canManage && <Button icon={<PlusOutlined />} onClick={() => addVariable(section.kind)}>添加</Button>}
                    {(variables[section.kind] ?? []).length === 0 ? (
                      <Typography.Text type="secondary">暂无数据</Typography.Text>
                    ) : (
                      <Table
                        rowKey={(row) => `${section.kind}-${row.name}`}
                        size="small"
                        dataSource={variables[section.kind] ?? []}
                        pagination={false}
                        columns={[
                          {
                            title: '变量名', key: 'name',
                            render: (_: unknown, row: Variable, index: number) => (
                              <Input style={{ width: '100%' }} value={row.name} disabled={!canManage}
                                onChange={(event) => updateVariable(section.kind, index, { name: event.target.value })} />
                            ),
                          },
                          {
                            title: '变量值', key: 'value',
                            render: (_: unknown, row: Variable, index: number) => (
                              <Input style={{ width: '100%' }} value={row.value} disabled={!canManage}
                                onChange={(event) => updateVariable(section.kind, index, { value: event.target.value })} />
                            ),
                          },
                          {
                            title: '是否启用', key: 'enabled', width: 120,
                            render: (_: unknown, row: Variable, index: number) => (
                              <Switch checked={row.enabled} disabled={!canManage}
                                onChange={(checked) => updateVariable(section.kind, index, { enabled: checked })} />
                            ),
                          },
                          {
                            title: '操作', key: 'actions', width: 80,
                            render: (_: unknown, __: Variable, index: number) => (canManage && (
                              <Button type="link" danger icon={<DeleteOutlined />}
                                onClick={() => removeVariable(section.kind, index)} />
                            )),
                          },
                        ]}
                      />
                    )}
                  </Fragment>
                ))}
                </>)}

              </Space>
  )
}

import type { Dispatch, SetStateAction } from 'react'
import { Button, Input, Modal, Popconfirm, Segmented, Select, Space, Table, Tag, Tooltip, Typography, Upload } from 'antd'
import { DeleteOutlined, DownloadOutlined, UploadOutlined } from '@ant-design/icons'
import { CodeEditor } from '@hermitix-orbit/plugin-ui'
import { editorLanguageOf } from './perfEditorUtils'
import { KIND_ACCEPT, KIND_LABEL, RESOURCE_KINDS, scriptAcceptOf, scriptFormatLabel, scriptKindFor } from './scenarioModel'
import type { ScenarioFile } from './scenarioModel'
import type { useScenarioFiles } from './useScenarioFiles'

type Files = ReturnType<typeof useScenarioFiles>

/** 脚本 / 资源文件的三个弹窗（选择脚本、已存在的文件、在线编辑）——纯展示件，状态全部经 props 进入。
 *  脚本弹窗的上传 kind / accept / 列表过滤按**当前引擎的脚本格式**驱动（S-217Ⓑ，scriptKindFor）。 */
export default function ScenarioFilePickers({ sf, busy, canManage, scriptFormat, engineExt }: {
  sf: Files; busy: boolean; canManage: boolean; scriptFormat: string; engineExt?: string
}) {
  const scriptKind = scriptKindFor(scriptFormat)
  const scriptAccept = scriptAcceptOf(scriptFormat, engineExt)
  const scriptLabel = scriptFormatLabel(scriptFormat, engineExt)
  const {
    jmxPickerOpen, setJmxPickerOpen, confirmJmxPicker, uploadFile, jmxScope, setJmxScope, loadProjectFiles,
    setJmxSearch, jmxSearch, scriptFiles, projectFiles, jmxChecked, setJmxChecked, removeFile,
    pickerOpen, setPickerOpen, saveFileState, kind, setKind, pickerScope, setPickerScope, pickerSearch, setPickerSearch,
    pickerPage, setPickerPage, pickerRows, pickerChecked, setPickerChecked, downloadFile,
    textFile, setTextFile, textValue, setTextValue, textBusy, saveTextEditor,
  } = sf
  return (<>
      <Modal
        title={scriptKind === 'JMX' ? '选择脚本' : `选择脚本（${scriptLabel}）`}
        open={jmxPickerOpen}
        onCancel={() => setJmxPickerOpen(false)}
        onOk={() => void confirmJmxPicker()}
        okText="确定"
        cancelText="取消"
        confirmLoading={busy}
        width={820}
        destroyOnHidden
      >
        <Space style={{ display: 'flex', justifyContent: 'space-between', marginBottom: 8, width: '100%' }}>
          <Space>
            {canManage && (
              <Upload
                beforeUpload={(file) => { void uploadFile(file as File, scriptKind); return false }}
                showUploadList={false}
                accept={scriptAccept}
              >
                <Button icon={<UploadOutlined />}>上传新文件</Button>
              </Upload>
            )}
            <Segmented
              value={jmxScope}
              onChange={(value) => {
                setJmxScope(value as 'scene' | 'project')
                if (value === 'project') {
                  void loadProjectFiles()
                }
              }}
              options={[{ value: 'scene', label: '本场景' }, { value: 'project', label: '本项目' }]}
            />
          </Space>
          <Input.Search
            allowClear
            placeholder="根据名称搜索"
            style={{ width: 240 }}
            onSearch={(value) => setJmxSearch(value.trim())}
          />
        </Space>
        <Typography.Text type="secondary">
          同一场景同时只有一个脚本生效。**本项目**范围可挑别的场景的脚本，确定时复制进本场景。删除脚本也在这里。
        </Typography.Text>
        <Table
          rowKey="id"
          size="small"
          style={{ marginTop: 8 }}
          locale={scriptKind === 'JMX' ? undefined : { emptyText: `还没有 ${scriptLabel} 脚本——点「上传新文件」上传` }}
          dataSource={jmxScope === 'project'
            ? (jmxSearch ? projectFiles.filter((file) => (file.filename ?? '').toLowerCase().includes(jmxSearch.toLowerCase())) : projectFiles)
              .filter((file) => file.kind === scriptKind)
            : (jmxSearch
              ? scriptFiles.filter((file) => (file.filename ?? '').toLowerCase().includes(jmxSearch.toLowerCase()))
              : scriptFiles)}
          rowSelection={{
            type: 'radio',
            selectedRowKeys: jmxChecked === null ? [] : [jmxChecked],
            onChange: (keys) => setJmxChecked(keys.length > 0 ? Number(keys[0]) : null),
          }}
          pagination={false}
          columns={[
            { title: '文件名', dataIndex: 'filename' },
            ...(jmxScope === 'project'
              ? [{ title: '所属场景', dataIndex: 'scenarioName', width: 160, render: (v?: string) => v || '—' }]
              : []),
            { title: '上传时间', dataIndex: 'createTime', width: 180, render: (v?: string) => v || '—' },
            {
              title: '状态', key: 'active', width: 110,
              render: (_: unknown, row: ScenarioFile) => (row.active === 1 ? <Tag color="green">当前脚本</Tag> : '—'),
            },
            {
              title: '操作', key: 'actions', width: 90,
              render: (_: unknown, row: ScenarioFile) => (canManage && (
                <Popconfirm title="删除该脚本文件？" onConfirm={() => void removeFile(row.id)}>
                  <Button type="link" danger icon={<DeleteOutlined />} />
                </Popconfirm>
              )),
            },
          ]}
        />
      </Modal>

      <Modal
        title="已存在的文件"
        open={pickerOpen}
        onCancel={() => setPickerOpen(false)}
        onOk={() => void saveFileState()}
        okText="确定"
        cancelText="取消"
        confirmLoading={busy}
        width={900}
        destroyOnHidden
      >
        <Space style={{ display: 'flex', justifyContent: 'space-between', marginBottom: 8, width: '100%' }}>
          <Space>
            <Select style={{ width: 200 }} value={kind} onChange={setKind} options={RESOURCE_KINDS} disabled={!canManage} />
            {canManage && (
              <Upload
                beforeUpload={(file) => { void uploadFile(file as File, kind); return false }}
                showUploadList={false}
                accept={KIND_ACCEPT[kind]}
              >
                <Button icon={<UploadOutlined />}>上传新文件</Button>
              </Upload>
            )}
            <Segmented
              value={pickerScope}
              onChange={(value) => {
                setPickerScope(value as 'scene' | 'project')
                if (value === 'project') {
                  void loadProjectFiles()
                }
              }}
              options={[{ value: 'scene', label: '本场景' }, { value: 'project', label: '本项目' }]}
            />
          </Space>
          <Input.Search
            allowClear
            placeholder="根据名称搜索"
            style={{ width: 240 }}
            onSearch={(value) => { setPickerSearch(value.trim()); setPickerPage(1) }}
          />
        </Space>
        <Typography.Text type="secondary">
          本场景：勾选的参与本次压测，取消勾选即停用。**本项目**：可挑别的场景的文件，确定时复制进本场景。
        </Typography.Text>
        <Table
          rowKey="id"
          size="small"
          style={{ marginTop: 8 }}
          dataSource={pickerScope === 'project'
            ? (pickerSearch
              ? projectFiles.filter((file) => (file.filename ?? '').toLowerCase().includes(pickerSearch.toLowerCase()))
              : projectFiles).filter((file) => file.kind !== scriptKind)
            : pickerRows}
          rowSelection={{ selectedRowKeys: pickerChecked, onChange: (keys) => setPickerChecked(keys as number[]) }}
          pagination={{
            pageSize: 5,
            current: pickerPage,
            onChange: setPickerPage,
            showSizeChanger: false,
            showQuickJumper: true,
            showTotal: (total) => `共 ${total} 条`,
          }}
          columns={[
            { title: '文件名', dataIndex: 'filename' },
            { title: '文件类型', dataIndex: 'kind', width: 130, render: (v: string) => KIND_LABEL[v] ?? v },
            ...(pickerScope === 'project'
              ? [{ title: '所属场景', dataIndex: 'scenarioName', width: 160, render: (v?: string) => v || '—' }]
              : []),
            { title: '上传时间', dataIndex: 'createTime', width: 180, render: (v?: string) => v || '—' },
            {
              title: '操作', key: 'actions', width: 110,
              render: (_: unknown, row: ScenarioFile) => (
                <Space size={4}>
                  <Tooltip title="下载">
                    <Button type="link" icon={<DownloadOutlined />} onClick={() => void downloadFile(row)} />
                  </Tooltip>
                  {canManage && (
                    <Popconfirm title="删除该文件？" onConfirm={() => void removeFile(row.id)}>
                      <Button type="link" danger icon={<DeleteOutlined />} />
                    </Popconfirm>
                  )}
                </Space>
              ),
            },
          ]}
        />
      </Modal>

      {/* 资源文件**在线编辑**（S-117）：文本 → Base64 写回 */}
      <Modal
        title={textFile ? `在线编辑：${textFile.filename}` : '在线编辑'}
        open={textFile !== null}
        onCancel={() => setTextFile(null)}
        confirmLoading={textBusy}
        okText="保存"
        okButtonProps={{ disabled: !canManage }}
        onOk={() => void saveTextEditor()}
        width={860}
        destroyOnHidden
      >
        <CodeEditor
          height={440}
          language={editorLanguageOf(textFile?.filename)}
          path={`file-${textFile?.id ?? 0}-${textFile?.filename ?? ''}`}
          value={textValue}
          onChange={setTextValue}
          readOnly={!canManage}
        />
      </Modal>
  </>)
}

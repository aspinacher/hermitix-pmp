import { Button, Divider, Input, Space, Typography } from 'antd'

/**
 * **监听器白名单**（能力 `listeners`，JMeter 特有）——解析脚本时按它收敛监听器。
 *
 * <p>白名单以外的监听器会被移除；没有「查看结果树」会自动补一个。</p>
 *
 * <p><b>为什么单独一个组件</b>：{@code PerfScenarioEditor.tsx} 已 2800+ 行（S-210 的 500 行门禁
 * 是**结构债**，本项不背锅但也不让它更糟）——这块自成一体，抽出后两边都好读。</p>
 */
export default function ListenerWhitelist({
  value, defaultValue, canManage, onChange, onSave,
}: {
  /** 当前白名单文本（逗号分隔）。 */
  value: string
  /** 平台默认（工作空间级设置；占位提示用）。 */
  defaultValue: string
  /** 有管理权限（可编辑 / 可保存）。 */
  canManage: boolean
  /** 文本变更。 */
  onChange: (next: string) => void
  /** 保存。 */
  onSave: () => void
}) {
  return (
    <>
      <Divider style={{ margin: '4px 0' }}>监听器白名单</Divider>
      <Space wrap>
        <Input
          style={{ width: 420 }}
          value={value}
          disabled={!canManage}
          placeholder={defaultValue}
          onChange={(event) => onChange(event.target.value)}
        />
        {canManage && <Button onClick={onSave}>保存</Button>}
        <Typography.Text type="secondary" style={{ fontSize: 12 }}>
          解析脚本时按它收敛监听器（guiclass 或标签名，逗号分隔）：白名单以外的监听器会被移除，
          没有「查看结果树」会自动补一个
        </Typography.Text>
      </Space>
    </>
  )
}

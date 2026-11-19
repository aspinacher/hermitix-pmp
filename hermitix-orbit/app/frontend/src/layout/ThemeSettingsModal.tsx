import { useState } from 'react'
import { Button, ColorPicker, Modal, Segmented, Space, Switch, Typography } from 'antd'
import { BgColorsOutlined } from '@ant-design/icons'
import { useTheme } from '../theme/ThemeProvider'
import { PRIMARY_PRESETS } from '../theme/theme'

/**
 * **外观设置**（S-232 P2）：明暗模式 + 主色 + 紧凑。
 *
 * <p><b>入口在用户菜单</b>——用户随时可改，**改完立即生效**（`ThemeProvider` 重渲染）。
 * 设置存**用户覆盖**（`localStorage`，按用户 id 隔离）⇒ 换设备要重设——
 * 这是有意的取舍：主题是纯 UI 偏好，与既有的 UI 偏好（左栏折叠态、列设置）同处，
 * **不必为它改表**。</p>
 *
 * <p><b>受控</b>：由用户菜单打开（菜单项点击要能触发弹窗，而菜单在别处 ⇒ 状态得提到能共用的地方）。
 * 也可自带按钮（{@link standalone}）用于别处。</p>
 */
export default function ThemeSettingsModal({
  open: controlledOpen,
  onClose,
  standalone = false,
}: {
  /** 受控的打开状态；不传则用内部状态 */
  open?: boolean
  /** 关闭回调 */
  onClose?: () => void
  /** 自带一个触发按钮（默认不带——由用户菜单打开） */
  standalone?: boolean
}) {
  const { settings, update, reset } = useTheme()
  const [innerOpen, setInnerOpen] = useState(false)
  const open = controlledOpen ?? innerOpen
  const close = () => {
    setInnerOpen(false)
    onClose?.()
  }

  return (
    <>
      {standalone && (
        <Button
          icon={<BgColorsOutlined />}
          onClick={() => setInnerOpen(true)}
          aria-label="外观设置"
          data-theme-settings="1"
        >
          外观
        </Button>
      )}

      <Modal
        title="外观"
        open={open}
        onCancel={close}
        onOk={close}
        okText="完成"
        cancelButtonProps={{ style: { display: 'none' } }}
        destroyOnHidden
        width={460}
      >
        <Space direction="vertical" size={20} style={{ display: 'flex', width: '100%' }}>
          <div>
            <Typography.Text strong>明暗模式</Typography.Text>
            <div style={{ marginTop: 8 }}>
              <Segmented
                value={settings.mode}
                onChange={(value) => update({ mode: value as typeof settings.mode })}
                options={[
                  { value: 'light', label: '白天' },
                  { value: 'dark', label: '黑夜' },
                  { value: 'auto', label: '跟随系统' },
                ]}
              />
            </div>
            <Typography.Paragraph type="secondary" style={{ marginTop: 6, marginBottom: 0, fontSize: 12 }}>
              「跟随系统」会随操作系统的明暗设置实时切换。
            </Typography.Paragraph>
          </div>

          <div>
            <Typography.Text strong>主色</Typography.Text>
            <div style={{ marginTop: 8, display: 'flex', gap: 8, flexWrap: 'wrap', alignItems: 'center' }}>
              {PRIMARY_PRESETS.map((preset) => (
                <Button
                  key={preset.value || 'default'}
                  size="small"
                  onClick={() => update({ primary: preset.value })}
                  style={{
                    background: preset.color,
                    borderColor: settings.primary === preset.value ? preset.color : undefined,
                    color: '#fff',
                    minWidth: 34,
                  }}
                  aria-label={preset.label}
                  title={preset.label}
                />
              ))}
              <ColorPicker
                value={settings.primary || undefined}
                onChange={(color) => update({ primary: color.toHexString() })}
                showText
                size="small"
                presets={[{ label: '预设', colors: PRIMARY_PRESETS.map((p) => p.color) }]}
              />
            </div>
          </div>

          <div style={{ display: 'flex', alignItems: 'center', justifyContent: 'space-between' }}>
            <div>
              <Typography.Text strong>紧凑模式</Typography.Text>
              <Typography.Paragraph type="secondary" style={{ marginTop: 4, marginBottom: 0, fontSize: 12 }}>
                缩小间距，一屏显示更多内容。
              </Typography.Paragraph>
            </div>
            <Switch checked={settings.compact} onChange={(checked) => update({ compact: checked })} />
          </div>

          <Button block onClick={reset}>恢复平台默认</Button>
        </Space>
      </Modal>
    </>
  )
}

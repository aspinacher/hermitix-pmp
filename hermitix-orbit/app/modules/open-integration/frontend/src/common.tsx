import { Alert, Button, Modal, Space, Typography } from 'antd'
import { WarningFilled } from '@ant-design/icons'
import type { ReactNode } from 'react'

/**
 * **加载失败的错误态**：列表页拉数失败时，除了全局提示（{@code showError}）之外，
 * 页面内还要有一块**看得见、可重试**的说明——否则用户只看到一张空表，
 * 不知道是「本来就没有」还是「没拉到」。
 *
 * <p>重试按钮直接回调重新拉数，避免用户只能靠刷新整页。</p>
 */
export function LoadErrorAlert({ error, onRetry, what }: {
  error: unknown
  onRetry: () => void
  /** 拉的是什么（如「API 客户端列表」） */
  what: string
}) {
  const text = error instanceof Error ? error.message : String(error)
  return (
    <Alert
      type="error"
      showIcon
      style={{ marginBottom: 12 }}
      message={`${what}加载失败`}
      description={text}
      action={
        <Button size="small" danger onClick={onRetry}>
          重试
        </Button>
      }
    />
  )
}

/**
 * **明文密钥一次性展示弹窗**。
 *
 * <p><b>只显一次</b>是硬约束：后端只在签发 / 轮换的那一次响应里返回明文 secret，
 * 之后一律是掩码。因此这个弹窗关闭即销毁明文（父组件同时清空 state），
 * 页面里不保留、不缓存、不写进列表数据。</p>
 *
 * <p>交互上刻意做成**需要用户主动确认**（而不是 toast 一闪而过）：密钥丢了只能重签，
 * 必须给足「复制走」的提示——故正文加粗说明「仅此一次」，并提供一键复制。</p>
 */
export function SecretRevealModal({
  open,
  secret,
  title = '密钥已签发',
  extra,
  onClose,
}: {
  open: boolean
  secret: string
  title?: string
  /** 补充说明（如「本次轮换的新密钥」） */
  extra?: ReactNode
  onClose: () => void
}) {
  return (
    <Modal
      open={open}
      title={title}
      onCancel={onClose}
      maskClosable={false}
      destroyOnHidden
      width={560}
      footer={
        <Button type="primary" onClick={onClose}>
          我已保存，关闭
        </Button>
      }
    >
      <Alert
        type="warning"
        showIcon
        icon={<WarningFilled />}
        message="明文密钥仅显示这一次"
        description="关闭本窗口后平台不再保存明文，也无法再次查看——请立刻复制到安全的地方。"
        style={{ marginBottom: 12 }}
      />
      {extra}
      <Typography.Paragraph
        copyable={{ text: secret, tooltips: ['复制密钥', '已复制'] }}
        code
        style={{ marginBottom: 0, wordBreak: 'break-all', fontSize: 13 }}
      >
        {secret}
      </Typography.Paragraph>
      <Space size={4} style={{ marginTop: 8 }}>
        <Typography.Text type="secondary" style={{ fontSize: 12 }}>
          复制后请尽快关闭本窗口。
        </Typography.Text>
      </Space>
    </Modal>
  )
}

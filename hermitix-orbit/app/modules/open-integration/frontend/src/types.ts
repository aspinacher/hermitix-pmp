/**
 * 开放集成域（M05）的共享类型与展示约定。
 *
 * <p>三页（API 客户端 / Webhook 订阅 / 外部连接器）共用这里的字段定义与状态映射，
 * 免得各页各写一份口径（同一个 status 在两页显示成两个词，是验收时最容易被挑出来的地方）。</p>
 */

/** API 客户端（api key）。明文 secret **只在签发/轮换那一次响应里**出现，列表一律用掩码。 */
export interface ApiKey {
  /**
   * 主键是 **ULID 字符串**（26 位 Crockford Base32），不是数字。
   *
   * <p>平台的横切规约 §3.1「新表用 ULID」决定了主键形态，故这里是 string。
   * 写 number 会让类型与实际不符（数字与字符串比较恒不等，id + 1 之类更会静默出错）。</p>
   */
  id: string
  name: string
  /** 生效中 / 已废弃 / 已吊销——后端取值以实际返回为准，未知值原样透出 */
  status?: string
  /** 掩码后的密钥（**明文永不在列表出现**） */
  maskedSecret?: string
  /** 最近一次调用时间；从未调用为 null */
  lastUsedAt?: string | null
  createTime?: string
  updateTime?: string
}

/** 签发（POST）/ 轮换（DELETE + {rotate:true}）的响应：secret 为**仅此一次**的明文。 */
export interface ApiKeyIssued {
  /** ULID 字符串（同 ApiKey.id） */
  id?: string
  name?: string
  secret?: string
  status?: string
  createTime?: string
}

/** Webhook 订阅。 */
export interface Webhook {
  /** ULID 字符串（同 ApiKey.id） */
  id: string
  name: string
  /** 订阅的事件类型；空数组 = 订阅全部事件 */
  events?: string[]
  url?: string
  /** 掩码后的签名密钥 */
  maskedSecret?: string
  enabled?: boolean
  createTime?: string
  updateTime?: string
}

/** Webhook 投递日志（抽屉内分页）。 */
export interface WebhookDelivery {
  /** ULID 字符串（同 ApiKey.id） */
  id: string
  /** 投递结局：成功 / 失败 / 待重投等，后端取值以实际返回为准 */
  status?: string
  /** 第几次尝试（1 起；首次投递为 1） */
  attempt?: number
  /** 上游返回的 HTTP 状态码 */
  httpStatus?: number
  /** 投递耗时（毫秒） */
  latencyMs?: number
  createdAt?: string
  errorMessage?: string
}

/** 外部连接器。 */
export interface Connector {
  /** ULID 字符串（同 ApiKey.id） */
  id: string
  /** 连接器类型（Jira 类等）；类型目录未在本域冻结契约内，故由用户直接填写 */
  type?: string
  name: string
  endpoint?: string
  enabled?: boolean
  createTime?: string
  updateTime?: string
}

/** 「测试连接」的回显结果（后端不真连外部，只回显探测结论）。 */
export interface ConnectorTestResult {
  ok: boolean
  message?: string
}

/** 状态 → 展示名与颜色。未知状态原样透出（不猜、不吞），避免把新状态显示成「未知」。 */
const STATUS_META: Record<string, { label: string; color: string }> = {
  ACTIVE: { label: '生效中', color: 'green' },
  ENABLED: { label: '生效中', color: 'green' },
  VALID: { label: '生效中', color: 'green' },
  DEPRECATED: { label: '已废弃', color: 'orange' },
  REVOKED: { label: '已吊销', color: 'red' },
  REVOKE: { label: '已吊销', color: 'red' },
  DISABLED: { label: '已停用', color: 'default' },
}

/** 投递结局 → 展示名与颜色。 */
const DELIVERY_STATUS_META: Record<string, { label: string; color: string }> = {
  SUCCESS: { label: '成功', color: 'green' },
  SUCCEEDED: { label: '成功', color: 'green' },
  DELIVERED: { label: '成功', color: 'green' },
  FAILED: { label: '失败', color: 'red' },
  ERROR: { label: '失败', color: 'red' },
  PENDING: { label: '待投递', color: 'orange' },
  RETRYING: { label: '重试中', color: 'orange' },
}

/** 取状态展示；未知状态回落到原值（配中性色），不臆造语义。 */
export function statusMeta(status?: string | null): { label: string; color: string } {
  const key = (status ?? '').trim()
  return STATUS_META[key.toUpperCase()] ?? { label: key || '—', color: 'default' }
}

/** 取投递结局展示；未知状态回落到原值。 */
export function deliveryStatusMeta(status?: string | null): { label: string; color: string } {
  const key = (status ?? '').trim()
  return DELIVERY_STATUS_META[key.toUpperCase()] ?? { label: key || '—', color: 'default' }
}

/** 长文本（URL / 端点 / 错误信息）截断展示：超出即省略号，悬停看全文。 */
export const LONG_TEXT_ELLIPSIS = { showTitle: false }

// 缺陷域共享常量（T-3 ratchet 拆分：从 DefectList.tsx 搬出，行为零改动；
// DefectDetail 等页从这里取，不经 DefectList 中转）。

/** 缺陷状态 → 标签颜色（与后端状态机一致） */
export const DEFECT_STATUS: Record<string, string> = {
  NEW: 'red',
  ASSIGNED: 'orange',
  FIXING: 'blue',
  VERIFIED: 'cyan',
  CLOSED: 'green',
  REOPENED: 'magenta',
}

/** 缺陷状态**显示名**内置默认（状态码固定、状态机不变；显示名可在「缺陷状态显示名」字典 `defect.status.options` 里改）。 */
export const DEFAULT_DEFECT_STATUSES = 'NEW:新建,ASSIGNED:已指派,FIXING:修复中,VERIFIED:已验证,CLOSED:已关闭,REOPENED:已重开'
/** 缺陷「环境」候选内置默认（输入框仍可自由填）；可在「缺陷环境候选」字典 `defect.environment.options` 里改。 */
export const DEFAULT_DEFECT_ENVIRONMENTS = '开发,测试,预发,生产'

/** 严重程度 → 标签颜色（取值见 {@link DEFAULT_SEVERITY}，可在基础配置里改） */
export const SEVERITY_COLOR: Record<string, string> = {
  致命: 'red',
  严重: 'volcano',
  一般: 'orange',
  微小: 'gold',
  建议: 'default',
  // 兼容旧取值（历史数据 / 自定义成 P0~P3 的部署）
  P0: 'red',
  P1: 'volcano',
  P2: 'orange',
  P3: 'default',
}

/** 工作类型码 → 中文名（与工作空间一致） */
export const WORK_TYPE_LABEL: Record<string, string> = {
  functional: '功能测试',
  performance: '性能测试',
  automation: '自动化测试',
  security: '安全测试',
  frontend: '前端测试',
  chaos: '混沌测试',
  replay: '流量回放测试',
  precise: '精准测试',
}

/** 严重程度默认取值：致命 / 严重 / 一般 / 微小 / 建议（基础配置 `defect.severity.options` 可改） */
export const DEFAULT_SEVERITY = ['致命', '严重', '一般', '微小', '建议']
/** 紧急程度默认取值：高 / 中 / 低（值仍用 HIGH/MEDIUM/LOW，展示成中文） */
export const DEFAULT_PRIORITY = ['HIGH', 'MEDIUM', 'LOW']

export const PRIORITY_LABEL: Record<string, string> = { HIGH: '高', MEDIUM: '中', LOW: '低' }
/** 缺陷类型默认选项：环境 / 应用 / 数据库 / 配置 / 其他（可在基础配置 `defect.category.options` 里改） */
export const DEFAULT_CATEGORIES = ['环境', '应用', '数据库', '配置', '其他']
/** 缺陷来源默认值（基础配置 `defect.source.options` 可改） */
export const DEFAULT_SOURCES = ['测试发现', '用户反馈', '上线发现', '代码评审', '其他']
/** 复现概率默认值（基础配置 `defect.repro.options` 可改） */
export const DEFAULT_REPROS = ['必现', '大概率', '小概率', '偶现', '无法复现']

/**
 * layout.config.ts —— 工作台布局自定义（FR-M30 / CORE-07）几何配置单一真源。
 *
 * 反硬编码纪律说明：断点阈值与列数为「设计契约固定值」——其口径由
 * docs/02_方案文档/解决方案-v1.md §3.5 响应式断点与 product/design-docs/page-layout-spec.md
 * 锁定，属前端呈现层工程参数，不是业务字典、种子数据或用户数据；集中本模块
 * 单一维护，组件与测试一律从本模块推导，禁止分散复制数值。
 * 与反硬编码禁止项（接口地址/端口/URL/业务阈值/字典/列表/用户数据）无涉：
 * 存储键为本地命名空间标识，不含端点信息。
 */

export type BreakpointKey = 'lg' | 'md' | 'sm' | 'xs';

export interface BreakpointDef {
  readonly key: BreakpointKey;
  /** 生效最小视口宽（px）；数组按 minWidth 降序，命中的第一个即当前断点 */
  readonly minWidth: number;
  /** 该断点下的工作台栅格列数 */
  readonly columns: number;
}

/** 断点表：与解决方案 §3.5（≥1440／1024–1440／768–1024／<768）一致 */
export const BREAKPOINT_DEFS: readonly BreakpointDef[] = [
  { key: 'lg', minWidth: 1440, columns: 12 },
  { key: 'md', minWidth: 1024, columns: 12 },
  { key: 'sm', minWidth: 768, columns: 8 },
  { key: 'xs', minWidth: 0, columns: 4 },
];

/** 无任何 matchMedia 命中时的兜底断点（最小屏，最保守布局） */
export const FALLBACK_BREAKPOINT: BreakpointKey = 'xs';

/** localStorage 键：本地命名空间标识（无端点/端口信息，不涉反硬编码禁止项） */
export const STORAGE_KEY = 'hermitix.workspace.layout';

/**
 * 偏好数据 schema 版本：与存储键共同构成版本边界——版本不符整块偏好作废、
 * 回落默认布局（FR-M30 验收点），不做逐字段猜测式合并。
 */
export const SCHEMA_VERSION = 1;

/** 栅格行高与间距（px）：跨断点不变，拖拽/缩放的像素换算基准 */
export const ROW_HEIGHT = 72;
export const GRID_GAP = 12;

/** 断点的 matchMedia 查询串（由配置推导，组件不拼字符串） */
export function mediaQueryFor(def: BreakpointDef): string {
  return `(min-width: ${def.minWidth}px)`;
}

/** 取断点列数；传入非法键时显式抛错（不静默兜底） */
export function columnsFor(breakpoint: BreakpointKey): number {
  const def = BREAKPOINT_DEFS.find((d) => d.key === breakpoint);
  if (!def) {
    throw new Error(`未知断点: ${breakpoint}（合法值见 BREAKPOINT_DEFS）`);
  }
  return def.columns;
}

/**
 * 断点解析：按 minWidth 降序取首个命中；全不命中回落 FALLBACK_BREAKPOINT。
 * matches 为可注入判定函数（默认 window.matchMedia），测试可完全掌控。
 */
export function resolveBreakpoint(matches: (query: string) => boolean): BreakpointKey {
  for (const def of BREAKPOINT_DEFS) {
    if (matches(mediaQueryFor(def))) {
      return def.key;
    }
  }
  return FALLBACK_BREAKPOINT;
}
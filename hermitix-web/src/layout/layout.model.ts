/**
 * layout.model.ts —— 布局模型与纯函数运算（无 DOM、无 React，可单测）。
 *
 * 模型：每个断点一份 `PanelPlacement[]`（面板在栅格上的格子坐标）。
 * 不变量由本模块强制：
 *   1) 同一断点内任意两块不重叠（resolveCollisions + compactVertical）；
 *   2) x+w 不超出断点列数、w/h 不小于面板 minW/minH；
 *   3) 布局始终覆盖面板登记表全部面板（缺即按首适配 packing 补齐）；
 *   4) 版本/结构不符的持久化数据整块作废（由 normalizePreference 返回 null），
 *      调用方回落默认布局——FR-M30「损坏或版本不匹配回落默认」验收点。
 */

import {
  BREAKPOINT_DEFS,
  SCHEMA_VERSION,
  columnsFor,
  type BreakpointKey,
} from './layout.config';

export interface PanelDefinition {
  readonly id: string;
  readonly title: string;
  /** 面板最小宽度（格） */
  readonly minW: number;
  /** 面板最小高度（格） */
  readonly minH: number;
  /** 内容占位说明：真实内容由对应业务切片注册，本骨架不附虚构业务数值 */
  readonly placeholder: string;
  /**
   * 真实内容渲染器（可选）。
   *
   * <p>口径（2026-12-08 治理批）：业务切片落地后，面板内容应由真实数据渲染，
   * 而非继续显示「随 XX 切片注册」的占位说明——占位说明一旦与事实脱节就成了说谎文案。
   * 未提供时回落 {@link placeholder}（骨架期行为不变，布局与持久化不受影响）。
   */
  readonly render?: () => React.ReactNode;
}

export interface PanelPlacement {
  panelId: string;
  x: number;
  y: number;
  w: number;
  h: number;
}

export type BreakpointLayout = PanelPlacement[];
export type LayoutMap = Record<BreakpointKey, BreakpointLayout>;

export interface LayoutPreference {
  readonly schemaVersion: number;
  readonly updatedAt: string;
  readonly layouts: LayoutMap;
}

const BREAKPOINT_KEYS: readonly BreakpointKey[] = BREAKPOINT_DEFS.map((d) => d.key);

/* ---------- 基础纯函数 ---------- */

export function clampInt(value: number, min: number, max: number): number {
  return Math.min(Math.max(value, min), max);
}

export function overlaps(a: PanelPlacement, b: PanelPlacement): boolean {
  return a.x < b.x + b.w && b.x < a.x + a.w && a.y < b.y + b.h && b.y < a.y + a.h;
}

function defById(defs: readonly PanelDefinition[]): Map<string, PanelDefinition> {
  return new Map(defs.map((d) => [d.id, d]));
}

/** 稳定排序键：先 y 后 x（compact/collision 处理顺序，保证确定性） */
function byYX(a: PanelPlacement, b: PanelPlacement): number {
  return a.y - b.y || a.x - b.x;
}

/**
 * 首适配 packing：在已有占用中为面板找第一个可放格子（按 y/x 升序扫描）。
 * 用于默认布局生成与 normalize 补齐缺失面板；扫描有界，防脏数据死循环。
 */
export function packPanel(
  occupied: readonly PanelPlacement[],
  def: PanelDefinition,
  columns: number,
): PanelPlacement {
  const bound = occupied.length + 64;
  for (let y = 0; y <= bound; y += 1) {
    for (let x = 0; x + def.minW <= columns; x += 1) {
      const candidate: PanelPlacement = { panelId: def.id, x, y, w: def.minW, h: def.minH };
      if (!occupied.some((p) => overlaps(p, candidate))) {
        return candidate;
      }
    }
  }
  // 理论上不可达（扫描上界已按面板数放宽）；防御性显式失败而非返回越界坐标
  throw new Error(`面板 ${def.id} 无法在 ${columns} 列内 packing（minW=${def.minW}）`);
}

/** 生成某断点默认布局：按登记顺序 packing，全部面板覆盖、无重叠 */
export function defaultLayoutFor(defs: readonly PanelDefinition[], breakpoint: BreakpointKey): BreakpointLayout {
  const columns = columnsFor(breakpoint);
  const list: BreakpointLayout = [];
  for (const def of defs) {
    list.push(packPanel(list, def, columns));
  }
  return list;
}

export function createDefaultLayouts(defs: readonly PanelDefinition[]): LayoutMap {
  return {
    lg: defaultLayoutFor(defs, 'lg'),
    md: defaultLayoutFor(defs, 'md'),
    sm: defaultLayoutFor(defs, 'sm'),
    xs: defaultLayoutFor(defs, 'xs'),
  };
}

/* ---------- 布局运算（移动/缩放/紧凑/避让） ---------- */

/**
 * 垂直紧凑：按 (y,x) 序逐面板上提至不碰撞为止。
 * 保证「无悬挂间隙」不变量；处理顺序确定，结果可复现。
 */
export function compactVertical(list: readonly PanelPlacement[]): BreakpointLayout {
  const sorted = [...list].sort(byYX);
  const placed: BreakpointLayout = [];
  for (const p of sorted) {
    const next = { ...p };
    while (next.y > 0) {
      const up = { ...next, y: next.y - 1 };
      if (placed.some((o) => overlaps(o, up))) {
        break;
      }
      next.y = up.y;
    }
    placed.push(next);
  }
  return placed;
}

/**
 * 碰撞避让：存在重叠时，把排序在后的面板推到前一块正下方。
 * 迭代有界（n²+n）；超限未解决则原样返回（移动被拒绝，由调用方保持原位）。
 */
export function resolveCollisions(list: readonly PanelPlacement[]): BreakpointLayout {
  let current = [...list];
  const bound = current.length * current.length + current.length;
  for (let round = 0; round < bound; round += 1) {
    const sorted = [...current].sort(byYX);
    let fixed = false;
    for (let i = 0; i < sorted.length && !fixed; i += 1) {
      for (let j = i + 1; j < sorted.length; j += 1) {
        if (!overlaps(sorted[i], sorted[j])) {
          continue;
        }
        sorted[j] = { ...sorted[j], y: sorted[i].y + sorted[i].h };
        fixed = true;
        break;
      }
    }
    current = sorted;
    if (!fixed) {
      return current;
    }
  }
  return [...list];
}

function replacePanel(
  list: readonly PanelPlacement[],
  panelId: string,
  patch: Partial<PanelPlacement>,
): BreakpointLayout {
  return list.map((p) => (p.panelId === panelId ? { ...p, ...patch } : { ...p }));
}

/**
 * 移动面板到目标格（越界钳制；被占则推让后紧凑）。
 * 返回新布局；面板不存在时原样返回。
 */
export function movePanel(
  list: readonly PanelPlacement[],
  defs: readonly PanelDefinition[],
  breakpoint: BreakpointKey,
  panelId: string,
  cell: { x: number; y: number },
): BreakpointLayout {
  const columns = columnsFor(breakpoint);
  const current = list.find((p) => p.panelId === panelId);
  if (!current) {
    return [...list];
  }
  const x = clampInt(Math.round(cell.x), 0, Math.max(0, columns - current.w));
  const y = Math.max(0, Math.round(cell.y));
  const moved = replacePanel(list, panelId, { x, y });
  return compactVertical(resolveCollisions(moved));
}

/**
 * 缩放面板到目标格数（w 钳制在 [minW, columns-x]；右侧贴边放不下最窄宽度则拒绝）。
 */
export function resizePanel(
  list: readonly PanelPlacement[],
  defs: readonly PanelDefinition[],
  breakpoint: BreakpointKey,
  panelId: string,
  size: { w: number; h: number },
): BreakpointLayout {
  const columns = columnsFor(breakpoint);
  const byId = defById(defs);
  const def = byId.get(panelId);
  const current = list.find((p) => p.panelId === panelId);
  if (!def || !current) {
    return [...list];
  }
  const maxW = columns - current.x;
  if (maxW < def.minW) {
    return [...list];
  }
  const w = clampInt(Math.round(size.w), def.minW, maxW);
  const h = Math.max(def.minH, Math.round(size.h));
  if (w === current.w && h === current.h) {
    return [...list];
  }
  const resized = replacePanel(list, panelId, { w, h });
  return compactVertical(resolveCollisions(resized));
}

/* ---------- 持久化数据清洗 ---------- */

function isPlainObject(value: unknown): value is Record<string, unknown> {
  return typeof value === 'object' && value !== null && !Array.isArray(value);
}

function isNonNegInt(value: unknown): value is number {
  return typeof value === 'number' && Number.isInteger(value) && value >= 0;
}

/**
 * 清洗单个断点布局：丢弃非法/越界/重复项，钳制合法项，补齐缺失面板，最后紧凑。
 * 返回 null 表示该断点结构损坏（调用方整块作废）。
 */
export function normalizeLayoutFor(
  raw: unknown,
  defs: readonly PanelDefinition[],
  breakpoint: BreakpointKey,
): BreakpointLayout | null {
  if (!Array.isArray(raw)) {
    return null;
  }
  const columns = columnsFor(breakpoint);
  const byId = defById(defs);
  const seen = new Set<string>();
  const kept: BreakpointLayout = [];
  for (const item of raw) {
    if (!isPlainObject(item)) {
      continue;
    }
    const panelId = item.panelId;
    const def = typeof panelId === 'string' ? byId.get(panelId) : undefined;
    if (!def || seen.has(def.id)) {
      continue;
    }
    const { x, y, w, h } = item;
    if (!isNonNegInt(x) || !isNonNegInt(y) || !isNonNegInt(w) || !isNonNegInt(h)) {
      continue;
    }
    if (w < 1 || h < 1) {
      continue;
    }
    if (x + w > columns) {
      continue; // 越界格丢弃，随后按默认补齐，不猜用户原意
    }
    seen.add(def.id);
    kept.push({
      panelId: def.id,
      x,
      y,
      w: clampInt(w, def.minW, columns),
      h: Math.max(def.minH, h),
    });
  }
  for (const def of defs) {
    if (!seen.has(def.id)) {
      kept.push(packPanel(kept, def, columns));
      seen.add(def.id);
    }
  }
  return compactVertical(kept);
}

/**
 * 清洗持久化偏好：schema 版本不符或结构损坏 → null（调用方回落默认布局）。
 * 单块placement 的小问题就地修复（丢弃/钳制/补齐），不牵连整份偏好。
 */
export function normalizePreference(raw: unknown, defs: readonly PanelDefinition[]): LayoutPreference | null {
  if (!isPlainObject(raw)) {
    return null;
  }
  if (raw.schemaVersion !== SCHEMA_VERSION) {
    return null;
  }
  if (!isPlainObject(raw.layouts)) {
    return null;
  }
  const layouts = {} as LayoutMap;
  for (const key of BREAKPOINT_KEYS) {
    const normalized = normalizeLayoutFor(raw.layouts[key], defs, key);
    if (!normalized) {
      return null;
    }
    layouts[key] = normalized;
  }
  const updatedAt = typeof raw.updatedAt === 'string' ? raw.updatedAt : new Date().toISOString();
  return { schemaVersion: SCHEMA_VERSION, updatedAt, layouts };
}

/* ---------- 比较 ---------- */

/** 规范化序列化（按 panelId 排序），用于脏检查与测试断言 */
export function canonicalLayoutJson(list: readonly PanelPlacement[]): string {
  return JSON.stringify([...list].sort((a, b) => a.panelId.localeCompare(b.panelId)));
}

export function canonicalLayoutMapJson(layouts: LayoutMap): string {
  const normalized: Record<string, BreakpointLayout> = {};
  for (const key of BREAKPOINT_KEYS) {
    normalized[key] = [...layouts[key]].sort((a, b) => a.panelId.localeCompare(b.panelId));
  }
  return JSON.stringify(normalized);
}

/** 单断点布局相等（顺序无关） */
export function isSameBreakpointLayout(a: readonly PanelPlacement[], b: readonly PanelPlacement[]): boolean {
  return canonicalLayoutJson(a) === canonicalLayoutJson(b);
}

export function isSameLayout(a: LayoutMap, b: LayoutMap): boolean {
  return canonicalLayoutMapJson(a) === canonicalLayoutMapJson(b);
}
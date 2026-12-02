import { describe, expect, it } from 'vitest';
import {
  BREAKPOINT_DEFS,
  SCHEMA_VERSION,
  columnsFor,
  mediaQueryFor,
  resolveBreakpoint,
} from './layout.config';
import {
  compactVertical,
  createDefaultLayouts,
  defaultLayoutFor,
  isSameBreakpointLayout,
  isSameLayout,
  movePanel,
  normalizeLayoutFor,
  normalizePreference,
  overlaps,
  packPanel,
  resizePanel,
  type PanelDefinition,
} from './layout.model';

/** 测试夹具：应用组成定义的小样本（与生产面板登记表解耦，不进交付物） */
const DEFS: readonly PanelDefinition[] = [
  { id: 'a', title: 'A', minW: 2, minH: 2, placeholder: 'pa' },
  { id: 'b', title: 'B', minW: 2, minH: 2, placeholder: 'pb' },
  { id: 'c', title: 'C', minW: 3, minH: 2, placeholder: 'pc' },
];

describe('layout.config', () => {
  it('断点表降序且列数齐全', () => {
    const widths = BREAKPOINT_DEFS.map((d) => d.minWidth);
    expect([...widths].sort((x, y) => y - x)).toEqual(widths);
    expect(BREAKPOINT_DEFS.map((d) => d.key)).toEqual(['lg', 'md', 'sm', 'xs']);
    expect(BREAKPOINT_DEFS.every((d) => d.columns > 0)).toBe(true);
  });

  it('查询串由配置推导，列数可查，未知断点显式抛错', () => {
    expect(mediaQueryFor({ key: 'lg', minWidth: 1440, columns: 12 })).toBe('(min-width: 1440px)');
    expect(columnsFor('lg')).toBe(12);
    expect(columnsFor('xs')).toBe(4);
    // @ts-expect-error 非法断点必须抛错而非兜底
    expect(() => columnsFor('xxl')).toThrow();
  });

  it('断点解析取首个命中，全不命中回落 xs', () => {
    expect(resolveBreakpoint((q) => q === '(min-width: 1440px)')).toBe('lg');
    expect(resolveBreakpoint((q) => q === '(min-width: 1024px)')).toBe('md');
    expect(resolveBreakpoint(() => false)).toBe('xs');
  });
});

describe('布局模型不变量', () => {
  it('默认布局覆盖全部面板、无重叠、不越界', () => {
    for (const def of BREAKPOINT_DEFS) {
      const layout = defaultLayoutFor(DEFS, def.key);
      expect(layout).toHaveLength(DEFS.length);
      for (const p of layout) {
        expect(p.x + p.w).toBeLessThanOrEqual(def.columns);
        expect(p.w).toBeGreaterThanOrEqual(DEFS.find((d) => d.id === p.panelId)!.minW);
      }
      for (let i = 0; i < layout.length; i += 1) {
        for (let j = i + 1; j < layout.length; j += 1) {
          expect(overlaps(layout[i], layout[j])).toBe(false);
        }
      }
    }
  });

  it('packPanel 首适配：放不进时抛显式错误', () => {
    const cols = 4;
    const first = packPanel([], DEFS[2], cols);
    expect(first).toEqual({ panelId: 'c', x: 0, y: 0, w: 3, h: 2 });
    const second = packPanel([first], DEFS[2], cols);
    expect(second).toEqual({ panelId: 'c', x: 0, y: 2, w: 3, h: 2 });
    // 列数小于 minW：显式失败，不返回越界坐标
    expect(() => packPanel([], DEFS[2], 2)).toThrow(/无法在 2 列内 packing/);
  });

  it('compactVertical 上提消除悬挂间隙且保持不重叠', () => {
    const list = [
      { panelId: 'a', x: 0, y: 3, w: 2, h: 2 },
      { panelId: 'b', x: 2, y: 5, w: 2, h: 2 },
    ];
    const compacted = compactVertical(list);
    expect(compacted.find((p) => p.panelId === 'a')!.y).toBe(0);
    expect(compacted.find((p) => p.panelId === 'b')!.y).toBe(0);
  });

  it('movePanel：目标被占时避让下推并紧凑，越界钳制', () => {
    const base = [
      { panelId: 'a', x: 0, y: 0, w: 2, h: 2 },
      { panelId: 'b', x: 2, y: 0, w: 2, h: 2 },
    ];
    // 语义：冲突时排序在后的面板被推到前一块正下方（预览与落库同一算法，WYSIWYG）
    const moved = movePanel(base, DEFS, 'lg', 'b', { x: 0, y: 0 });
    expect(moved.find((p) => p.panelId === 'b')).toEqual({ panelId: 'b', x: 0, y: 2, w: 2, h: 2 });
    expect(moved.find((p) => p.panelId === 'a')).toEqual({ panelId: 'a', x: 0, y: 0, w: 2, h: 2 });
    // 越界目标钳制在列数内：xs 仅 4 列，w=2 的 b 最远 x=2
    const clamped = movePanel(base, DEFS, 'xs', 'b', { x: 99, y: 0 });
    expect(clamped.find((p) => p.panelId === 'b')!.x).toBe(2);
    // 不存在的面板原样返回
    expect(movePanel(base, DEFS, 'lg', 'zz', { x: 0, y: 0 })).toEqual(base);
  });

  it('resizePanel：缩放宽夹钳、贴边放不下最窄宽度则拒绝', () => {
    const base = [{ panelId: 'a', x: 0, y: 0, w: 3, h: 2 }];
    const shrunk = resizePanel(base, DEFS, 'lg', 'a', { w: 1, h: 4 });
    expect(shrunk[0]).toEqual({ panelId: 'a', x: 0, y: 0, w: 2, h: 4 });
    // xs 4 列：a 已 x=0,w=3 → maxW=4 允许；改 x=2（maxW=2 < minW?=2 相等允许）
    const edge = resizePanel([{ panelId: 'c', x: 2, y: 0, w: 1, h: 2 }], DEFS, 'xs', 'c', { w: 3, h: 2 });
    // c minW=3，maxW=2 → 拒绝，原样
    expect(edge).toEqual([{ panelId: 'c', x: 2, y: 0, w: 1, h: 2 }]);
  });

  it('normalizeLayoutFor：丢弃越界/非法/重复，补齐缺失面板', () => {
    const raw = [
      { panelId: 'a', x: 0, y: 0, w: 2, h: 2 },
      { panelId: 'a', x: 3, y: 0, w: 2, h: 2 }, // 重复 panelId：后者丢弃
      { panelId: 'b', x: 3, y: 0, w: 2, h: 2 }, // xs 4 列：3+2 越界 → 丢弃后按默认补齐
      { panelId: 'zz', x: 0, y: 0, w: 1, h: 1 }, // 未登记：丢弃
      'not-an-object', // 非法项：跳过
    ];
    const normalized = normalizeLayoutFor(raw, DEFS, 'xs');
    expect(normalized).not.toBeNull();
    const ids = normalized!.map((p) => p.panelId);
    expect(new Set(ids)).toEqual(new Set(['a', 'b', 'c']));
    for (const p of normalized!) {
      expect(p.x + p.w).toBeLessThanOrEqual(4);
    }
  });

  it('normalizePreference：版本不符/结构损坏整块作废，placement 小问题就地修', () => {
    expect(normalizePreference(null, DEFS)).toBeNull();
    expect(normalizePreference({ schemaVersion: 999, layouts: {} }, DEFS)).toBeNull();
    expect(normalizePreference({ schemaVersion: SCHEMA_VERSION }, DEFS)).toBeNull();
    expect(
      normalizePreference({ schemaVersion: SCHEMA_VERSION, layouts: { lg: 'nope', md: [], sm: [], xs: [] } }, DEFS),
    ).toBeNull();
    const repaired = normalizePreference(
      {
        schemaVersion: SCHEMA_VERSION,
        updatedAt: '2026-12-02T00:00:00.000Z',
        layouts: {
          lg: [{ panelId: 'a', x: 0, y: 0, w: 2, h: 2 }],
          md: [],
          sm: [],
          xs: [],
        },
      },
      DEFS,
    );
    expect(repaired).not.toBeNull();
    expect(repaired!.updatedAt).toBe('2026-12-02T00:00:00.000Z');
    expect(repaired!.layouts.lg.map((p) => p.panelId).sort()).toEqual(['a', 'b', 'c']);
    expect(repaired!.layouts.sm).toHaveLength(3);
  });

  it('isSameLayout 与顺序无关；canonical 序列化稳定', () => {
    const l1 = createDefaultLayouts(DEFS);
    const l2 = createDefaultLayouts(DEFS);
    expect(isSameLayout(l1, l2)).toBe(true);
    expect(isSameBreakpointLayout(l1.lg, [...l2.lg].reverse())).toBe(true);
    const changed = movePanel(l1.lg, DEFS, 'lg', 'a', { x: 4, y: 0 });
    expect(isSameBreakpointLayout(l1.lg, changed)).toBe(false);
    expect(isSameLayout(l1, { ...l2, lg: changed })).toBe(false);
  });
});
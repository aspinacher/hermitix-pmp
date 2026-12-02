import { act, renderHook } from '@testing-library/react';
import { describe, expect, it } from 'vitest';
import { BREAKPOINT_DEFS, SCHEMA_VERSION, mediaQueryFor, type BreakpointKey } from './layout.config';
import { createDefaultLayouts, type PanelDefinition } from './layout.model';
import { createLayoutStorage, type KeyValueStorage } from './layout.storage';
import { useWorkspaceLayout, type MediaQueryListLike } from './useWorkspaceLayout';

const DEFS: readonly PanelDefinition[] = [
  { id: 'a', title: 'A', minW: 2, minH: 2, placeholder: 'pa' },
  { id: 'b', title: 'B', minW: 2, minH: 2, placeholder: 'pb' },
  { id: 'c', title: 'C', minW: 3, minH: 2, placeholder: 'pc' },
];

const STORAGE_KEY = 'hermitix.workspace.layout';

function memKv(): KeyValueStorage & { dump(): Map<string, string> } {
  const map = new Map<string, string>();
  return {
    dump: () => map,
    getItem: (key) => map.get(key) ?? null,
    setItem: (key, value) => {
      map.set(key, value);
    },
    removeItem: (key) => {
      map.delete(key);
    },
  };
}

function fixedMatcher(active: BreakpointKey, captureChange?: (listener: () => void) => void) {
  const query = mediaQueryFor(BREAKPOINT_DEFS.find((d) => d.key === active)!);
  return (q: string): MediaQueryListLike => ({
    matches: q === query,
    addEventListener: (_type, listener) => {
      captureChange?.(listener);
    },
    removeEventListener: () => undefined,
  });
}

function setup(active: BreakpointKey = 'lg') {
  const kv = memKv();
  const view = renderHook(() =>
    useWorkspaceLayout(DEFS, { storage: createLayoutStorage(kv), matchMedia: fixedMatcher(active) }),
  );
  return { kv, view };
}

describe('useWorkspaceLayout 状态机（FR-M30）', () => {
  it('初始：按断点给出默认布局，无脏标记', () => {
    const { view } = setup('lg');
    expect(view.result.current.breakpoint).toBe('lg');
    expect(view.result.current.columns).toBe(12);
    expect(view.result.current.placements).toHaveLength(3);
    expect(view.result.current.isDirty).toBe(false);
    expect(view.result.current.editing).toBe(false);
  });

  it('非编辑态移动/缩放被拒绝（不静默改布局）', () => {
    const { view } = setup();
    const before = view.result.current.placements.map((p) => `${p.panelId}:${p.x},${p.y}`);
    act(() => view.result.current.move('a', { x: 4, y: 4 }));
    act(() => view.result.current.resize('a', { w: 6, h: 5 }));
    expect(view.result.current.placements.map((p) => `${p.panelId}:${p.x},${p.y}`)).toEqual(before);
    expect(view.result.current.isDirty).toBe(false);
  });

  it('编辑态移动 → 脏标记 → 保存落库 → 恢复还原 → 重置默认并持久化', () => {
    const { kv, view } = setup('lg');
    act(() => view.result.current.startEdit());
    act(() => view.result.current.move('a', { x: 6, y: 0 }));
    const moved = view.result.current.placements.find((p) => p.panelId === 'a')!;
    expect(moved.x).toBe(6);
    expect(view.result.current.isDirty).toBe(true);

    let saved = false;
    act(() => {
      saved = view.result.current.save();
    });
    expect(saved).toBe(true);
    expect(kv.dump().has(STORAGE_KEY)).toBe(true);
    expect(view.result.current.isDirty).toBe(false);

    act(() => view.result.current.move('a', { x: 0, y: 3 }));
    expect(view.result.current.isDirty).toBe(true);
    act(() => view.result.current.restore());
    expect(view.result.current.placements.find((p) => p.panelId === 'a')!.x).toBe(6);
    expect(view.result.current.isDirty).toBe(false);

    act(() => view.result.current.resetDefault());
    const defaults = createDefaultLayouts(DEFS);
    expect(view.result.current.placements.map((p) => `${p.panelId}:${p.x},${p.y}`)).toEqual(
      defaults.lg.map((p) => `${p.panelId}:${p.x},${p.y}`),
    );
    expect(view.result.current.isDirty).toBe(false);
    const persisted = JSON.parse(kv.dump().get(STORAGE_KEY)!);
    expect(persisted.schemaVersion).toBe(SCHEMA_VERSION);
  });

  it('断点分布局独立：lg 的移动不影响重新挂载的 xs 实例', () => {
    const kv = memKv();
    const lgView = renderHook(() =>
      useWorkspaceLayout(DEFS, { storage: createLayoutStorage(kv), matchMedia: fixedMatcher('lg') }),
    );
    act(() => lgView.result.current.startEdit());
    act(() => lgView.result.current.move('a', { x: 6, y: 0 }));
    act(() => lgView.result.current.save());

    const xsView = renderHook(() =>
      useWorkspaceLayout(DEFS, { storage: createLayoutStorage(kv), matchMedia: fixedMatcher('xs') }),
    );
    expect(xsView.result.current.breakpoint).toBe('xs');
    expect(xsView.result.current.placements.find((p) => p.panelId === 'a')!.x).toBe(0);
    const stored = JSON.parse(kv.dump().get(STORAGE_KEY)!);
    expect(stored.layouts.lg.find((p: { panelId: string }) => p.panelId === 'a').x).toBe(6);
  });

  it('损坏持久化数据：加载回落默认且不报错', () => {
    const kv = memKv();
    kv.setItem(STORAGE_KEY, '{broken');
    const view = renderHook(() =>
      useWorkspaceLayout(DEFS, { storage: createLayoutStorage(kv), matchMedia: fixedMatcher('lg') }),
    );
    expect(view.result.current.isDirty).toBe(false);
    expect(view.result.current.error).toBeNull();
  });

  it('保存失败：显式 error 且 save 返回 false', () => {
    const failing: KeyValueStorage = {
      getItem: () => null,
      setItem: () => {
        throw new Error('QuotaExceededError');
      },
      removeItem: () => undefined,
    };
    const view = renderHook(() =>
      useWorkspaceLayout(DEFS, { storage: createLayoutStorage(failing), matchMedia: fixedMatcher('lg') }),
    );
    act(() => view.result.current.startEdit());
    act(() => view.result.current.move('a', { x: 4, y: 0 }));
    let ok = true;
    act(() => {
      ok = view.result.current.save();
    });
    expect(ok).toBe(false);
    expect(view.result.current.error).toMatch(/保存布局偏好失败/);
    act(() => view.result.current.clearError());
    expect(view.result.current.error).toBeNull();
  });

  it('断点订阅：change 事件触发断点切换与布局切换', () => {
    let changeListener: (() => void) | null = null;
    const holder: { active: BreakpointKey } = { active: 'lg' };
    const matcher = (q: string): MediaQueryListLike => {
      const def = BREAKPOINT_DEFS.find((d) => mediaQueryFor(d) === q)!;
      return {
        matches: holder.active === def.key,
        addEventListener: (_type, listener) => {
          changeListener = listener;
        },
        removeEventListener: () => undefined,
      };
    };
    const view = renderHook(() => useWorkspaceLayout(DEFS, { storage: createLayoutStorage(memKv()), matchMedia: matcher }));
    expect(view.result.current.breakpoint).toBe('lg');
    holder.active = 'xs';
    act(() => changeListener?.());
    expect(view.result.current.breakpoint).toBe('xs');
    expect(view.result.current.columns).toBe(4);
  });
});
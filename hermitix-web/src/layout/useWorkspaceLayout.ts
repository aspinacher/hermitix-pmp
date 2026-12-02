/**
 * useWorkspaceLayout.ts —— 工作台布局状态机（FR-M30）。
 *
 * 状态分层：
 *   - pref（已保存快照）＝持久化真源，供「恢复上次保存」与脏检查；
 *   - draft（活动草稿）＝编辑期实时布局，按断点分图存放，切不断点互不覆盖；
 *   - breakpoint＝matchMedia 实算，随视口变化自动切换活动布局。
 * 保存语义：保存＝持久化当前草稿；恢复上次＝放弃未存改动回到上次保存；
 * 重置默认＝回落默认布局并立即持久化。未持久化的失败必须显式上报（error），
 * 不允许静默丢弃。
 */

import { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import { BREAKPOINT_DEFS, SCHEMA_VERSION, columnsFor, mediaQueryFor, resolveBreakpoint, type BreakpointKey } from './layout.config';
import {
  createDefaultLayouts,
  isSameLayout,
  movePanel,
  resizePanel,
  type BreakpointLayout,
  type LayoutMap,
  type LayoutPreference,
  type PanelDefinition,
} from './layout.model';
import { createLayoutStorage, type LayoutStorage } from './layout.storage';

export interface MediaQueryListLike {
  readonly matches: boolean;
  addEventListener?(type: 'change', listener: () => void): void;
  removeEventListener?(type: 'change', listener: () => void): void;
}

export interface WorkspaceLayoutOptions {
  storage?: LayoutStorage;
  matchMedia?: (query: string) => MediaQueryListLike;
}

export interface WorkspaceLayoutApi {
  readonly breakpoint: BreakpointKey;
  readonly columns: number;
  /** 当前断点活动草稿（原始顺序） */
  readonly activeLayout: BreakpointLayout;
  /** 按面板登记顺序排列的活动放置（渲染用） */
  readonly placements: readonly PanelPlacementLike[];
  readonly isDirty: boolean;
  readonly editing: boolean;
  readonly error: string | null;
  startEdit(): void;
  stopEdit(): void;
  save(): boolean;
  restore(): void;
  resetDefault(): void;
  move(panelId: string, cell: { x: number; y: number }): void;
  resize(panelId: string, size: { w: number; h: number }): void;
  clearError(): void;
}

export interface PanelPlacementLike {
  panelId: string;
  x: number;
  y: number;
  w: number;
  h: number;
}

function cloneLayoutMap(layouts: LayoutMap): LayoutMap {
  const out = {} as LayoutMap;
  for (const key of Object.keys(layouts) as BreakpointKey[]) {
    out[key] = layouts[key].map((p) => ({ ...p }));
  }
  return out;
}

function browserMatcher(query: string): MediaQueryListLike {
  if (typeof window === 'undefined' || typeof window.matchMedia !== 'function') {
    return { matches: false };
  }
  return window.matchMedia(query);
}

/** 经可注入匹配器解析断点；匹配器抛错按不命中处理（回落最小断点） */
function resolveFrom(matcher: (query: string) => MediaQueryListLike): BreakpointKey {
  return resolveBreakpoint((query) => {
    try {
      return matcher(query).matches;
    } catch {
      return false;
    }
  });
}

export function useWorkspaceLayout(
  panels: readonly PanelDefinition[],
  options: WorkspaceLayoutOptions = {},
): WorkspaceLayoutApi {
  const storageRef = useRef<LayoutStorage | null>(options.storage ?? null);
  const storageErrorRef = useRef<string | null>(null);
  if (!storageRef.current && !options.storage) {
    try {
      storageRef.current = createLayoutStorage();
    } catch (error) {
      // 本地存储不可用：不静默兜底，记下原因，保存/加载路径显式上报
      storageErrorRef.current = error instanceof Error ? error.message : String(error);
    }
  }

  const loadInitial = useCallback((): LayoutPreference => {
    const storage = storageRef.current;
    if (storage) {
      try {
        const loaded = storage.load(panels);
        if (loaded) {
          return loaded;
        }
      } catch (error) {
        storageErrorRef.current = error instanceof Error ? error.message : String(error);
      }
    }
    return {
      schemaVersion: SCHEMA_VERSION,
      updatedAt: new Date().toISOString(),
      layouts: createDefaultLayouts(panels),
    };
  }, [panels]);

  const [pref, setPref] = useState<LayoutPreference>(loadInitial);
  const [draft, setDraft] = useState<LayoutMap>(() => cloneLayoutMap(pref.layouts));
  const [editing, setEditing] = useState(false);
  const [error, setError] = useState<string | null>(storageErrorRef.current);

  const matcher = options.matchMedia ?? browserMatcher;
  const [breakpoint, setBreakpoint] = useState<BreakpointKey>(() => resolveFrom(matcher));

  useEffect(() => {
    const subscriptions: Array<{ mql: MediaQueryListLike; listener: () => void }> = [];
    let disposed = false;
    const recompute = () => {
      if (disposed) {
        return;
      }
      setBreakpoint(resolveFrom(matcher));
    };
    // 断点订阅：按配置表逐查询挂 change 监听（查询串由 mediaQueryFor 推导，
    // 不在此复制阈值）；无 addEventListener 的匹配器退化为仅初始解析。
    for (const def of BREAKPOINT_DEFS) {
      try {
        const mql = matcher(mediaQueryFor(def));
        if (mql.addEventListener) {
          mql.addEventListener('change', recompute);
          subscriptions.push({ mql, listener: recompute });
        }
      } catch {
        // 单个查询失败不影响其余订阅
      }
    }
    return () => {
      disposed = true;
      for (const { mql, listener } of subscriptions) {
        mql.removeEventListener?.('change', listener);
      }
    };
  }, [matcher]);

  const columns = columnsFor(breakpoint);

  const activeLayout = draft[breakpoint];
  const placements = useMemo(() => {
    const byId = new Map(activeLayout.map((p) => [p.panelId, p]));
    return panels
      .map((def) => byId.get(def.id))
      .filter((p): p is PanelPlacementLike => Boolean(p));
  }, [activeLayout, panels]);

  const isDirty = !isSameLayout(draft, pref.layouts);

  const persist = useCallback(
    (layouts: LayoutMap): boolean => {
      const storage = storageRef.current;
      if (!storage) {
        setError(storageErrorRef.current ?? '本地存储不可用，布局偏好未持久化');
        return false;
      }
      const next: LayoutPreference = {
        schemaVersion: SCHEMA_VERSION,
        updatedAt: new Date().toISOString(),
        layouts,
      };
      try {
        storage.save(next);
        setPref(next);
        return true;
      } catch (storageError) {
        setError(storageError instanceof Error ? storageError.message : String(storageError));
        return false;
      }
    },
    [],
  );

  const save = useCallback((): boolean => persist(draft), [draft, persist]);

  const restore = useCallback(() => {
    setDraft(cloneLayoutMap(pref.layouts));
  }, [pref.layouts]);

  const resetDefault = useCallback(() => {
    const defaults = createDefaultLayouts(panels);
    setDraft(defaults);
    persist(defaults);
  }, [panels, persist]);

  const move = useCallback(
    (panelId: string, cell: { x: number; y: number }) => {
      if (!editing) {
        return;
      }
      setDraft((prev) => ({
        ...prev,
        [breakpoint]: movePanel(prev[breakpoint], panels, breakpoint, panelId, cell),
      }));
    },
    [breakpoint, editing, panels],
  );

  const resize = useCallback(
    (panelId: string, size: { w: number; h: number }) => {
      if (!editing) {
        return;
      }
      setDraft((prev) => ({
        ...prev,
        [breakpoint]: resizePanel(prev[breakpoint], panels, breakpoint, panelId, size),
      }));
    },
    [breakpoint, editing, panels],
  );

  return {
    breakpoint,
    columns,
    activeLayout,
    placements,
    isDirty,
    editing,
    error,
    startEdit: useCallback(() => setEditing(true), []),
    stopEdit: useCallback(() => setEditing(false), []),
    save,
    restore,
    resetDefault,
    move,
    resize,
    clearError: useCallback(() => setError(null), []),
  };
}
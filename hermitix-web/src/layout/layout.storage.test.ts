import { describe, expect, it } from 'vitest';
import { SCHEMA_VERSION } from './layout.config';
import { createDefaultLayouts, type PanelDefinition } from './layout.model';
import { LayoutStorageError, createLayoutStorage, type KeyValueStorage } from './layout.storage';

const DEFS: readonly PanelDefinition[] = [
  { id: 'a', title: 'A', minW: 2, minH: 2, placeholder: 'pa' },
  { id: 'b', title: 'B', minW: 3, minH: 2, placeholder: 'pb' },
];

function memKv(initial?: Record<string, string>): KeyValueStorage & { dump(): Map<string, string> } {
  const map = new Map<string, string>(Object.entries(initial ?? {}));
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

describe('布局持久化（FR-M30：保存/恢复/损坏回落）', () => {
  it('空存储 load 返回 null（调用方用默认布局）', () => {
    const storage = createLayoutStorage(memKv());
    expect(storage.load(DEFS)).toBeNull();
  });

  it('save→load 往返一致', () => {
    const kv = memKv();
    const storage = createLayoutStorage(kv);
    const pref = {
      schemaVersion: SCHEMA_VERSION,
      updatedAt: '2026-12-02T10:00:00.000Z',
      layouts: createDefaultLayouts(DEFS),
    };
    storage.save(pref);
    expect(kv.dump().size).toBe(1);
    const loaded = storage.load(DEFS);
    expect(loaded).not.toBeNull();
    expect(loaded!.updatedAt).toBe('2026-12-02T10:00:00.000Z');
    expect(loaded!.layouts.lg).toEqual(pref.layouts.lg);
  });

  it('JSON 损坏 → null（回落默认，不猜测半份数据）', () => {
    const storage = createLayoutStorage(memKv({ 'hermitix.workspace.layout': '{oops' }));
    expect(storage.load(DEFS)).toBeNull();
  });

  it('schema 版本不符 → null（整块作废）', () => {
    const raw = JSON.stringify({
      schemaVersion: SCHEMA_VERSION + 1,
      updatedAt: 'x',
      layouts: createDefaultLayouts(DEFS),
    });
    const storage = createLayoutStorage(memKv({ 'hermitix.workspace.layout': raw }));
    expect(storage.load(DEFS)).toBeNull();
  });

  it('越界 placement 被丢弃并补齐，不牵连整份偏好', () => {
    const layouts = createDefaultLayouts(DEFS);
    layouts.lg = [{ panelId: 'a', x: 0, y: 0, w: 2, h: 2 }];
    (layouts.lg[0] as { w: number }).w = 99; // 越界：xs 4 列放不下
    const raw = JSON.stringify({ schemaVersion: SCHEMA_VERSION, updatedAt: 'x', layouts });
    const storage = createLayoutStorage(memKv({ 'hermitix.workspace.layout': raw }));
    const loaded = storage.load(DEFS);
    expect(loaded).not.toBeNull();
    expect(loaded!.layouts.xs.map((p) => p.panelId).sort()).toEqual(['a', 'b']);
  });

  it('save 写入失败 → 显式 LayoutStorageError，不静默吞掉', () => {
    const failing: KeyValueStorage = {
      getItem: () => null,
      setItem: () => {
        throw new Error('QuotaExceededError');
      },
      removeItem: () => undefined,
    };
    const storage = createLayoutStorage(failing);
    expect(() =>
      storage.save({ schemaVersion: SCHEMA_VERSION, updatedAt: 'x', layouts: createDefaultLayouts(DEFS) }),
    ).toThrow(LayoutStorageError);
  });

  it('clear 只移除本命名空间键', () => {
    const kv = memKv({ 'hermitix.workspace.layout': 'x', 'other.key': 'keep' });
    createLayoutStorage(kv).clear();
    expect(kv.dump().has('hermitix.workspace.layout')).toBe(false);
    expect(kv.dump().get('other.key')).toBe('keep');
  });
});
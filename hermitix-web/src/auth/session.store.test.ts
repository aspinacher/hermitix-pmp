import { describe, expect, it } from 'vitest';
import {
  SESSION_STORAGE_KEY,
  SessionStorageError,
  createSessionStore,
  type KeyValueStorage,
} from './session.store';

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

describe('会话令牌持久化（FR-M01：会话级隔离与显式失败）', () => {
  it('空存储 load 返回 null（按未登录处理）', () => {
    expect(createSessionStore(memKv()).load()).toBeNull();
  });

  it('save→load 往返一致，且只占本命名空间一个键', () => {
    const kv = memKv();
    const store = createSessionStore(kv);

    store.save('tok-1');

    expect(store.load()).toBe('tok-1');
    expect(kv.dump().size).toBe(1);
    expect(kv.dump().has(SESSION_STORAGE_KEY)).toBe(true);
  });

  it('clear 清除令牌（登出与失效统一入口）', () => {
    const kv = memKv();
    const store = createSessionStore(kv);
    store.save('tok-1');

    store.clear();

    expect(store.load()).toBeNull();
  });

  it('反例：存储写入失败显式抛错（禁静默吞掉——未持久化必须让用户看见）', () => {
    const failing: KeyValueStorage = {
      getItem: () => null,
      setItem: () => {
        throw new Error('quota exceeded');
      },
      removeItem: () => undefined,
    };

    expect(() => createSessionStore(failing).save('tok-1')).toThrow(SessionStorageError);
  });

  it('反例：存储读取失败显式抛错（禁把故障当未登录静默放行）', () => {
    const failing: KeyValueStorage = {
      getItem: () => {
        throw new Error('unavailable');
      },
      setItem: () => undefined,
      removeItem: () => undefined,
    };

    expect(() => createSessionStore(failing).load()).toThrow(SessionStorageError);
  });
});

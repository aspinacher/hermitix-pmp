/**
 * session.store.ts —— 会话令牌持久化（FR-M01 / AUTH-01 切片）。
 *
 * 口径：
 *   - 存 sessionStorage（标签页级会话）：关标签页即失效，禁跨会话残留；
 *     localStorage 会把令牌留到浏览器关闭，与「登出立即失效」的验收口径相悖。
 *   - 只存令牌本身，用户名等展示信息随会话自检获取，避免两处存同一事实（双存储）。
 *   - 存储后端可注入（KeyValueStorage），测试用内存实现；默认取 window.sessionStorage，
 *     不可用时构造即显式失败（fail-fast），不在代码里伪造可用存储。
 */

/** 存储键：本地命名空间标识（无端点/端口信息，不涉反硬编码禁止项） */
export const SESSION_STORAGE_KEY = 'hermitix.auth.session';

export interface KeyValueStorage {
  getItem(key: string): string | null;
  setItem(key: string, value: string): void;
  removeItem(key: string): void;
}

export class SessionStorageError extends Error {
  readonly cause?: unknown;

  constructor(message: string, cause?: unknown) {
    super(message);
    this.name = 'SessionStorageError';
    this.cause = cause;
  }
}

export interface SessionStore {
  /** 读取令牌；无令牌或数据损坏返回 null（调用方按未登录处理） */
  load(): string | null;
  /** 写入令牌；失败显式抛错（禁静默吞掉——未持久化必须让用户看见） */
  save(token: string): void;
  /** 清除令牌（登出与失效清��统一入口） */
  clear(): void;
}

/** 浏览器 sessionStorage 适配；禁用场景下访问即抛，调用方显式处置 */
export function browserSessionStorage(): KeyValueStorage {
  if (typeof window === 'undefined' || !window.sessionStorage) {
    throw new SessionStorageError('当前环境无浏览器会话存储（window.sessionStorage 不可用），登录态无法保持');
  }
  return {
    getItem(key: string): string | null {
      return window.sessionStorage.getItem(key);
    },
    setItem(key: string, value: string): void {
      window.sessionStorage.setItem(key, value);
    },
    removeItem(key: string): void {
      window.sessionStorage.removeItem(key);
    },
  };
}

export function createSessionStore(kv: KeyValueStorage = browserSessionStorage()): SessionStore {
  return {
    load(): string | null {
      let raw: string | null = null;
      try {
        raw = kv.getItem(SESSION_STORAGE_KEY);
      } catch (error) {
        throw new SessionStorageError('读取会话失败：会话存储不可用', error);
      }
      if (raw === null || raw.length === 0) {
        return null;
      }
      return raw;
    },
    save(token: string): void {
      try {
        kv.setItem(SESSION_STORAGE_KEY, token);
      } catch (error) {
        throw new SessionStorageError('保存会话失败：会话存储不可用或空间不足', error);
      }
    },
    clear(): void {
      try {
        kv.removeItem(SESSION_STORAGE_KEY);
      } catch (error) {
        throw new SessionStorageError('清除会话失败：会话存储不可用', error);
      }
    },
  };
}

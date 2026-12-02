/**
 * layout.storage.ts —— 布局偏好的持久化读写（FR-M30）。
 *
 * 语义分层（与需求验收逐条对应）：
 *   - load()：读不到/JSON 损坏/结构或版本不符 → 返回 null（调用方回落默认布局；
 *     「损坏或版本不匹配回落默认、不白屏」在此实现）。
 *   - save()：写入失败（配额满/隐私模式）→ 抛 LayoutStorageError，由 UI 显式提示，
 *     绝不静默吞掉——未持久化必須让用户看见（IR-17 验收诚实）。
 *   - clear()：仅移除本命名空间键，不碰其它本地数据。
 *
 * 存储后端可注入（KeyValueStorage），测试用内存实现；默认取 window.localStorage，
 * 不可用时构造即显式失败（fail-fast），不在代码里伪造可用存储。
 */

import { STORAGE_KEY } from './layout.config';
import { normalizePreference, type LayoutPreference, type PanelDefinition } from './layout.model';

export class LayoutStorageError extends Error {
  readonly cause?: unknown;

  constructor(message: string, cause?: unknown) {
    super(message);
    this.name = 'LayoutStorageError';
    this.cause = cause;
  }
}

export interface KeyValueStorage {
  getItem(key: string): string | null;
  setItem(key: string, value: string): void;
  removeItem(key: string): void;
}

export interface LayoutStorage {
  load(defs: readonly PanelDefinition[]): LayoutPreference | null;
  save(preference: LayoutPreference): void;
  clear(): void;
}

/** 浏览器 localStorage 适配；隐私模式/禁用场景下访问即抛，调用方显式处置 */
export function browserKeyValueStorage(): KeyValueStorage {
  if (typeof window === 'undefined' || !window.localStorage) {
    throw new LayoutStorageError('当前环境无浏览器本地存储（window.localStorage 不可用），布局偏好无法持久化');
  }
  return {
    getItem(key: string): string | null {
      return window.localStorage.getItem(key);
    },
    setItem(key: string, value: string): void {
      window.localStorage.setItem(key, value);
    },
    removeItem(key: string): void {
      window.localStorage.removeItem(key);
    },
  };
}

export function createLayoutStorage(kv: KeyValueStorage = browserKeyValueStorage()): LayoutStorage {
  return {
    load(defs: readonly PanelDefinition[]): LayoutPreference | null {
      let raw: string | null = null;
      try {
        raw = kv.getItem(STORAGE_KEY);
      } catch (error) {
        throw new LayoutStorageError('读取布局偏好失败：本地存储不可用', error);
      }
      if (raw === null) {
        return null;
      }
      let parsed: unknown;
      try {
        parsed = JSON.parse(raw);
      } catch {
        return null; // 数据损坏：回落默认（不猜测、不修复半份）
      }
      return normalizePreference(parsed, defs);
    },

    save(preference: LayoutPreference): void {
      try {
        kv.setItem(STORAGE_KEY, JSON.stringify(preference));
      } catch (error) {
        throw new LayoutStorageError('保存布局偏好失败：本地存储不可用或空间不足，偏好未持久化', error);
      }
    },

    clear(): void {
      try {
        kv.removeItem(STORAGE_KEY);
      } catch (error) {
        throw new LayoutStorageError('清除布局偏好失败：本地存储不可用', error);
      }
    },
  };
}
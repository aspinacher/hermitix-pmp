/**
 * monitorrecord.api.ts —— 「性能监控采样记录」接口客户端（FR-M15 / G114 CRUD 批次续）。
 *
 * 契约真源＝hermitix-orbit PerformanceController：
 *   - POST /api/v1/testing/perf/runs/monitors {id,runId,tps,avgResponseMs,errorCount}
 *     → 201 {id} / 409 {message:对象不存在|重复} / 403 {message:无权限}
 *
 * 权限口径（FR-M02）：记录监控需 performance:write（性能演练留痕）——403 由后端统一拒绝，
 * 前端不本地补偿。
 *
 * 反硬编码纪律：端点路径是接口契约（相对路径走 dev/preview 代理），禁写绝对地址。
 */

import { AuthError, AuthNetworkError } from '../auth/auth.contracts';

/** 接口相对路径（契约真源＝hermitix-orbit PerformanceController） */
export const MONITOR_RECORD_ENDPOINTS = {
  record: '/api/v1/testing/perf/runs/monitors',
} as const;

/** 监控采样请求体（id/runId/tps/avgResponseMs/errorCount 五字段） */
export interface MonitorRecordRequest {
  readonly id: string;
  readonly runId: string;
  readonly tps: number;
  readonly avgResponseMs: number;
  readonly errorCount: number;
}

/** 记录响应 */
export interface MonitorRecordResponse {
  readonly id: string;
}

async function readErrorMessage(response: Response, fallback: string): Promise<string> {
  try {
    const body = (await response.json()) as { message?: string };
    if (body && typeof body.message === 'string' && body.message.length > 0) {
      return body.message;
    }
  } catch {
    // 响应体非 JSON 或已损坏：用统一兜底文案
  }
  return fallback;
}

async function send<T>(path: string, init: RequestInit): Promise<T> {
  let response: Response;
  try {
    response = await fetch(path, {
      ...init,
      headers: { Accept: 'application/json', ...(init.headers ?? {}) },
    });
  } catch (error) {
    throw new AuthNetworkError('无法连接后端服务，请确认后端已启动', error);
  }
  if (!response.ok) {
    throw new AuthError(await readErrorMessage(response, '请求失败，请稍后重试'), response.status);
  }
  return (await response.json()) as T;
}

/** 记录监控采样（201 返回采样标识；403/409 透出领域文案） */
export async function monitorRecord(
  token: string,
  request: MonitorRecordRequest,
): Promise<MonitorRecordResponse> {
  return send<MonitorRecordResponse>(MONITOR_RECORD_ENDPOINTS.record, {
    method: 'POST',
    headers: { Authorization: `Bearer ${token}`, 'Content-Type': 'application/json' },
    body: JSON.stringify(request),
  });
}

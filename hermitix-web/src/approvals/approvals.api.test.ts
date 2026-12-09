import { describe, expect, it, vi } from 'vitest';
import {
  APPROVAL_ENDPOINTS,
  approve,
  mapPending,
  pendingApprovals,
  reject,
  type PendingApprovalRaw,
} from './approvals.api';
import { AuthError, AuthNetworkError } from '../auth/auth.contracts';

function jsonResponse(body: unknown, status: number): Response {
  return new Response(JSON.stringify(body), {
    status,
    headers: { 'Content-Type': 'application/json' },
  });
}

const RAW: PendingApprovalRaw = {
  source: 'CHANGE',
  code: 'CR-BL-1',
  kind: '变更请求',
  summary: '口径变更',
  applicant: 'zhangqm',
  projectCode: 'PRJ-A',
  waitingHours: 6,
};

describe('审批接口客户端（FR-M28：契约与语义映射）', () => {
  it('正例：待办字段按原型语义映射（apvNo→code／apvType→kind／objectRef→summary／domain→source）', () => {
    const mapped = mapPending(RAW);

    expect(mapped.approvalNo).toBe('CR-BL-1');
    expect(mapped.approvalType).toBe('变更请求');
    expect(mapped.objectRef).toBe('口径变更');
    expect(mapped.domain).toBe('CHANGE');
    expect(mapped.applicant).toBe('zhangqm');
    // 项目维度与等待时长由后端投影透出（前端不编造）
    expect(mapped.projectCode).toBe('PRJ-A');
    expect(mapped.waitingHours).toBe(6);
  });

  it('正例：后端可空字段映射为空串／null（禁伪造数值冒充业务事实）', () => {
    const mapped = mapPending({
      ...RAW,
      summary: null,
      applicant: null,
      projectCode: null,
      waitingHours: null,
    });

    expect(mapped.objectRef).toBe('');
    expect(mapped.applicant).toBeNull();
    expect(mapped.projectCode).toBeNull();
    expect(mapped.waitingHours).toBeNull();
  });

  it('正例：拉取待办走相对路径并带 Bearer 令牌', async () => {
    const fetchMock = vi.fn().mockImplementation(() => Promise.resolve(jsonResponse({ items: [RAW], total: 1 }, 200)));
    vi.stubGlobal('fetch', fetchMock);

    const items = await pendingApprovals('tok-1');

    expect(items).toHaveLength(1);
    expect(items[0].approvalNo).toBe('CR-BL-1');
    expect(fetchMock).toHaveBeenCalledWith(
      APPROVAL_ENDPOINTS.pending,
      expect.objectContaining({
        method: 'GET',
        headers: expect.objectContaining({ Authorization: 'Bearer tok-1' }),
      }),
    );
    expect(String(fetchMock.mock.calls[0][0])).not.toMatch(/^https?:/);
  });

  it('正例：响应无 items 字段时返回空数组（禁抛错）', async () => {
    vi.stubGlobal('fetch', vi.fn().mockImplementation(() => Promise.resolve(jsonResponse({}, 200))));

    expect(await pendingApprovals('tok-1')).toEqual([]);
  });

  it('正例：通过动作提交 source 与 code（禁只传展示名）', async () => {
    const fetchMock = vi.fn().mockResolvedValue(
      jsonResponse({ source: 'CHANGE', code: 'CR-BL-1', action: 'APPROVED', auditId: 'AUD-1' }, 200),
    );
    vi.stubGlobal('fetch', fetchMock);

    const result = await approve('tok-1', 'CHANGE', 'CR-BL-1');

    expect(result.action).toBe('APPROVED');
    expect(fetchMock).toHaveBeenCalledWith(
      APPROVAL_ENDPOINTS.approve,
      expect.objectContaining({
        method: 'POST',
        body: JSON.stringify({ source: 'CHANGE', code: 'CR-BL-1' }),
      }),
    );
  });

  it('正例：驳回动作携带意见', async () => {
    const fetchMock = vi.fn().mockResolvedValue(
      jsonResponse({ source: 'CHANGE', code: 'CR-BL-1', action: 'REJECTED', auditId: 'AUD-2' }, 200),
    );
    vi.stubGlobal('fetch', fetchMock);

    const result = await reject('tok-1', 'CHANGE', 'CR-BL-1', '口径待补');

    expect(result.action).toBe('REJECTED');
    expect(fetchMock).toHaveBeenCalledWith(
      APPROVAL_ENDPOINTS.reject,
      expect.objectContaining({
        body: JSON.stringify({ source: 'CHANGE', code: 'CR-BL-1', reason: '口径待补' }),
      }),
    );
  });

  it('反例：已决事项 409 透传服务端统一文案（禁前端自行拼装差异文案）', async () => {
    vi.stubGlobal(
      'fetch',
      vi.fn().mockImplementation(() => Promise.resolve(jsonResponse({ message: '该事项已审批' }, 409))),
    );

    const failure = await approve('tok-1', 'CHANGE', 'CR-BL-1').catch((error: unknown) => error);

    expect(failure).toBeInstanceOf(AuthError);
    expect((failure as AuthError).status).toBe(409);
    expect((failure as AuthError).message).toBe('该事项已审批');
  });

  it('反例：网络不可达与服务拒绝分开建模', async () => {
    vi.stubGlobal('fetch', vi.fn().mockRejectedValue(new Error('offline')));

    const failure = await pendingApprovals('tok-1').catch((error: unknown) => error);

    expect(failure).toBeInstanceOf(AuthNetworkError);
    expect(failure).not.toBeInstanceOf(AuthError);
  });
});

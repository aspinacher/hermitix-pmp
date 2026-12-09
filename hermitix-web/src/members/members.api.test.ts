import { describe, expect, it, vi } from 'vitest';
import { MEMBER_ENDPOINTS, addMember, leaveMember, memberList } from './members.api';
import { AuthError, AuthNetworkError } from '../auth/auth.contracts';

function jsonResponse(body: unknown, status: number): Response {
  return new Response(JSON.stringify(body), {
    status,
    headers: { 'Content-Type': 'application/json' },
  });
}

const DETAILS = {
  code: 'PRJ-1',
  name: '智慧园区一期',
  owner: 'zhangqm',
  members: ['zhangqm', 'lisi'],
  memberDetails: [
    { username: 'zhangqm', joinedAt: '2026-11-23T09:15:00Z', active: true },
    { username: 'lisi', joinedAt: '2026-11-24T16:28:00Z', active: false },
  ],
};

describe('项目成员接口客户端（FR-M02：明细真源与动作契约）', () => {
  it('正例：拉取成员走相对路径并带 Bearer 令牌', async () => {
    const fetchMock = vi.fn().mockImplementation(() => Promise.resolve(jsonResponse(DETAILS, 200)));
    vi.stubGlobal('fetch', fetchMock);

    const view = await memberList('tok-1', 'PRJ-1');

    expect(view.members).toHaveLength(2);
    expect(view.members[0].username).toBe('zhangqm');
    expect(view.members[0].joinedAt).toBe('2026-11-23T09:15:00Z');
    expect(view.members[1].active).toBe(false);
    expect(fetchMock).toHaveBeenCalledWith(
      MEMBER_ENDPOINTS.space('PRJ-1'),
      expect.objectContaining({
        method: 'GET',
        headers: expect.objectContaining({ Authorization: 'Bearer tok-1' }),
      }),
    );
    expect(String(fetchMock.mock.calls[0][0])).not.toMatch(/^https?:/);
  });

  it('正例：明细缺失时退化为仅账号（加入时间/状态无真源不编造）', async () => {
    vi.stubGlobal(
      'fetch',
      vi.fn().mockImplementation(() =>
        Promise.resolve(jsonResponse({ code: 'PRJ-1', members: ['zhangqm'] }, 200)),
      ),
    );

    const view = await memberList('tok-1', 'PRJ-1');

    expect(view.members).toEqual([{ username: 'zhangqm', joinedAt: null, active: true, roleCodes: [] }]);
  });

  it('正例：添加成员提交账号与角色码', async () => {
    const fetchMock = vi.fn().mockImplementation(() =>
      Promise.resolve(jsonResponse({ projectCode: 'PRJ-1', username: 'wangwu' }, 201)),
    );
    vi.stubGlobal('fetch', fetchMock);

    await addMember('tok-1', 'PRJ-1', 'wangwu', 'PROJECT_MEMBER');

    expect(fetchMock).toHaveBeenCalledWith(
      MEMBER_ENDPOINTS.add('PRJ-1'),
      expect.objectContaining({
        method: 'POST',
        body: JSON.stringify({ username: 'wangwu', roleCode: 'PROJECT_MEMBER' }),
      }),
    );
  });

  it('正例：移出成员走 leave 端点（禁前端自造删除语义）', async () => {
    const fetchMock = vi.fn().mockImplementation(() => Promise.resolve(new Response(null, { status: 204 })));
    vi.stubGlobal('fetch', fetchMock);

    await leaveMember('tok-1', 'PRJ-1', 'lisi');

    expect(String(fetchMock.mock.calls[0][0])).toContain('/members/lisi/leave');
  });

  it('反例：重复添加成员 409 统一文案透传', async () => {
    vi.stubGlobal(
      'fetch',
      vi.fn().mockImplementation(() => Promise.resolve(jsonResponse({ message: '成员已在项目中' }, 409))),
    );

    const failure = await addMember('tok-1', 'PRJ-1', 'zhangqm', 'PROJECT_MEMBER').catch(
      (error: unknown) => error,
    );

    expect(failure).toBeInstanceOf(AuthError);
    expect((failure as AuthError).status).toBe(409);
    expect((failure as AuthError).message).toBe('成员已在项目中');
  });

  it('反例：最后一名负责人不能退出 409 透传', async () => {
    vi.stubGlobal(
      'fetch',
      vi.fn().mockImplementation(() =>
        Promise.resolve(jsonResponse({ message: '最后一名负责人不能退出' }, 409)),
      ),
    );

    const failure = await leaveMember('tok-1', 'PRJ-1', 'zhangqm').catch((error: unknown) => error);

    expect(failure).toBeInstanceOf(AuthError);
    expect((failure as AuthError).message).toBe('最后一名负责人不能退出');
  });

  it('反例：非成员与不存在统一 404 透传（禁泄露存在性）', async () => {
    vi.stubGlobal(
      'fetch',
      vi.fn().mockImplementation(() => Promise.resolve(jsonResponse({ message: '对象不存在' }, 404))),
    );

    const failure = await memberList('tok-1', 'PRJ-X').catch((error: unknown) => error);

    expect(failure).toBeInstanceOf(AuthError);
    expect((failure as AuthError).status).toBe(404);
  });

  it('反例：网络不可达与服务拒绝分开建模', async () => {
    vi.stubGlobal('fetch', vi.fn().mockRejectedValue(new Error('offline')));

    const failure = await memberList('tok-1', 'PRJ-1').catch((error: unknown) => error);

    expect(failure).toBeInstanceOf(AuthNetworkError);
    expect(failure).not.toBeInstanceOf(AuthError);
  });
});

/**
 * ApprovalsPage.tsx —— 「我的审批」页（原型 m01-21 / FR-M28）。
 *
 * 契约：待办来自 GET /api/v1/mgmt/approvals（跨域真源：M06 设计基线 PENDING＋
 * M26 变更 CR FILED＋M07 发布放行 DRAFT）；动作经 approve／reject 两端点，
 * **驳回必填意见**（前端先校验，后端亦守 REJECT_REQUIRES_REASON）。
 *
 * 页面口径：
 *   - 审批类型筛选（全部／立项审批／变更审批／发布放行，对应后端来源域 DESIGN／CHANGE／RELEASE）。
 *   - 空态是正常业务态（无待办）——显示明确空态，不报错、不伪造数值。
 *   - 动作后重新拉取待办（列表即当前真源，不本地乐观改数）。
 *   - 审批动作只做「是否放行」的状态推进，不改写执行证据（FR-M28）。
 */

import { Alert, Button, Card, Empty, Input, Modal, Select, Space, Table, Tag, Typography } from 'antd';
import { useCallback, useEffect, useMemo, useState } from 'react';
import { AuthError, AuthNetworkError } from '../auth/auth.contracts';
import { useAuth } from '../auth/AuthProvider';
import {
  approve,
  pendingApprovals,
  reject,
  type ApprovalFilter,
  type PendingApproval,
} from '../approvals/approvals.api';

const FILTER_OPTIONS: ReadonlyArray<{ value: ApprovalFilter; label: string }> = [
  { value: 'ALL', label: '全部' },
  { value: 'DESIGN', label: '立项审批' },
  { value: 'CHANGE', label: '变更审批' },
  { value: 'RELEASE', label: '发布放行' },
];

export default function ApprovalsPage(): React.JSX.Element {
  const { token } = useAuth();
  const [items, setItems] = useState<PendingApproval[]>([]);
  const [filter, setFilter] = useState<ApprovalFilter>('ALL');
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);
  const [rejectTarget, setRejectTarget] = useState<PendingApproval | null>(null);
  const [reason, setReason] = useState('');
  const [acting, setActing] = useState(false);

  const reload = useCallback(async () => {
    if (!token) {
      setItems([]);
      setLoading(false);
      return;
    }
    setLoading(true);
    setError(null);
    try {
      setItems(await pendingApprovals(token));
    } catch (cause: unknown) {
      setError(
        cause instanceof AuthError || cause instanceof AuthNetworkError
          ? cause.message
          : '加载待审批事项失败，请稍后重试',
      );
    } finally {
      setLoading(false);
    }
  }, [token]);

  useEffect(() => {
    void reload();
  }, [reload]);

  const visible = useMemo(
    () => (filter === 'ALL' ? items : items.filter((item) => item.source === filter)),
    [items, filter],
  );

  async function runApprove(item: PendingApproval): Promise<void> {
    if (!token) {
      return;
    }
    setActing(true);
    setError(null);
    try {
      await approve(token, item.source, item.approvalNo);
      await reload();
    } catch (cause: unknown) {
      setError(
        cause instanceof AuthError || cause instanceof AuthNetworkError
          ? cause.message
          : '审批失败，请稍后重试',
      );
    } finally {
      setActing(false);
    }
  }

  async function runReject(): Promise<void> {
    if (!token || !rejectTarget) {
      return;
    }
    if (reason.trim().length === 0) {
      // 驳回必填意见（前端先拦，后端亦守同一口径）
      setError('驳回必填意见');
      return;
    }
    setActing(true);
    setError(null);
    try {
      await reject(token, rejectTarget.source, rejectTarget.approvalNo, reason.trim());
      setRejectTarget(null);
      setReason('');
      await reload();
    } catch (cause: unknown) {
      setError(
        cause instanceof AuthError || cause instanceof AuthNetworkError
          ? cause.message
          : '驳回失败，请稍后重试',
      );
    } finally {
      setActing(false);
    }
  }

  return (
    <main className="approvals-page">
      <header className="page-head">
        <Typography.Title level={3}>我的审批</Typography.Title>
        <Typography.Paragraph type="secondary">
          跨域汇总立项／变更／发布放行待审批事项；驳回必填意见，审批留痕可追。
        </Typography.Paragraph>
      </header>

      {error && (
        <Alert
          type="error"
          showIcon
          title={error}
          closable
          onClose={() => setError(null)}
          className="approvals-error"
        />
      )}

      <Space className="approvals-filters">
        <span>审批类型</span>
        <Select<ApprovalFilter>
          value={filter}
          options={FILTER_OPTIONS.map((option) => ({ value: option.value, label: option.label }))}
          onChange={(value) => setFilter(value)}
          style={{ width: 160 }}
          aria-label="审批类型"
        />
        <Button onClick={() => void reload()} loading={loading}>
          刷新
        </Button>
      </Space>

      <Card variant="borderless">
        {visible.length === 0 && !loading ? (
          <Empty description="暂无待审批事项" />
        ) : (
          <Table<PendingApproval>
            rowKey={(row) => `${row.source}:${row.approvalNo}`}
            dataSource={visible}
            loading={loading}
            pagination={false}
            columns={[
              { title: '审批ID', dataIndex: 'approvalNo', key: 'approvalNo' },
              { title: '审批类型', dataIndex: 'approvalType', key: 'approvalType' },
              {
                title: '审批对象',
                dataIndex: 'objectRef',
                key: 'objectRef',
                render: (value: string) => value || '—',
              },
              {
                title: '来源域',
                dataIndex: 'domain',
                key: 'domain',
                render: (value: string) => <Tag>{value}</Tag>,
              },
              {
                title: '发起人',
                dataIndex: 'applicant',
                key: 'applicant',
                render: (value: string | null) => value || '—',
              },
              {
                title: '操作',
                key: 'actions',
                render: (_value: unknown, row: PendingApproval) => (
                  <Space>
                    <Button
                      type="primary"
                      size="small"
                      aria-label={`通过 ${row.approvalNo}`}
                      disabled={acting}
                      onClick={() => void runApprove(row)}
                    >
                      通过
                    </Button>
                    <Button
                      size="small"
                      aria-label={`驳回 ${row.approvalNo}`}
                      disabled={acting}
                      onClick={() => {
                        setRejectTarget(row);
                        setReason('');
                        setError(null);
                      }}
                    >
                      驳回
                    </Button>
                  </Space>
                ),
              },
            ]}
          />
        )}
      </Card>

      <Modal
        title="驳回（必填意见）"
        open={rejectTarget !== null}
        onCancel={() => setRejectTarget(null)}
        onOk={() => void runReject()}
        okText="确认驳回"
        cancelText="取消"
        confirmLoading={acting}
      >
        <Typography.Paragraph type="secondary">
          审批对象：{rejectTarget?.approvalNo ?? ''}
        </Typography.Paragraph>
        <Input.TextArea
          aria-label="驳回意见"
          rows={3}
          value={reason}
          onChange={(event) => setReason(event.target.value)}
          placeholder="请填写驳回意见（必填）"
        />
      </Modal>
    </main>
  );
}

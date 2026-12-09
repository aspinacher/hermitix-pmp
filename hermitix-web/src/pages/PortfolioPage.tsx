/**
 * PortfolioPage.tsx —— 「项目组合总览」页（原型 m01-20 / FR-M27）。
 *
 * 契约：PM 视角跨项目一屏——所处阶段、待审批数、开放风险数、最近发布状态；逐项目鉴权，
 * 无权限项目不出现且不进计数；组合计数与逐项目明细一致（FR-M27 验收三条）。
 *
 * 页面口径：
 *   - 统计卡与表格**同源**：待审批合计＝各行 pendingApprovals 之和，开放风险合计＝各行
 *     openRisks 之和（后端保证 total=明细行数；前端合计由明细实算，禁另取口径）。
 *   - 阶段筛选只影响**明细展示**；统计卡为组合口径（可见项目数不因筛选变化），
 *     避免「筛选后计数与明细不一致」的歧义。
 *   - 「里程碑进度」「健康度」两列不在本实现：FR-M27 验收未要求且后端无真源，
 *     禁在前端编造（原型设计稿扩展，待后端补投影后再接）。
 */

import { Alert, Button, Card, Descriptions, Drawer, Empty, Select, Space, Spin, Statistic, Table, Tag, Typography } from 'antd';
import { useCallback, useEffect, useMemo, useState } from 'react';
import { AuthError, AuthNetworkError } from '../auth/auth.contracts';
import { useAuth } from '../auth/AuthProvider';
import { Link } from 'react-router-dom';
import { portfolioDetail, portfolioOverview, type PortfolioRow, type StageFilter } from '../portfolio/portfolio.api';
import { pendingApprovals, type PendingApproval } from '../approvals/approvals.api';

const STAGE_FILTER_OPTIONS: ReadonlyArray<{ value: StageFilter; label: string }> = [
  { value: 'ALL', label: '全部阶段' },
  { value: '需求基线', label: '需求基线' },
  { value: '设计评审', label: '设计评审' },
  { value: '测试执行', label: '测试执行' },
  { value: '发布验收', label: '发布验收' },
  { value: '复盘', label: '复盘' },
];

export default function PortfolioPage(): React.JSX.Element {
  const { token } = useAuth();
  const [rows, setRows] = useState<PortfolioRow[]>([]);
  const [owner, setOwner] = useState('');
  const [filter, setFilter] = useState<StageFilter>('ALL');
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState<string | null>(null);
  const [drill, setDrill] = useState<PortfolioRow | null>(null);
  const [drillLoading, setDrillLoading] = useState(false);
  const [drillError, setDrillError] = useState<string | null>(null);
  /** 下钻逐项明细（审批待办按项目过滤；同一只读投影——与首屏计数同源）。 */
  const [drillItems, setDrillItems] = useState<PendingApproval[]>([]);

  const reload = useCallback(async () => {
    if (!token) {
      setRows([]);
      setLoading(false);
      return;
    }
    setLoading(true);
    setError(null);
    try {
      const overview = await portfolioOverview(token);
      // readonly 数组 → 可变 state（复制一层，禁直接持有只读引用）
      setRows([...overview.items]);
      setOwner(overview.owner);
    } catch (cause: unknown) {
      setError(
        cause instanceof AuthError || cause instanceof AuthNetworkError
          ? cause.message
          : '加载项目组合总览失败，请稍后重试',
      );
    } finally {
      setLoading(false);
    }
  }, [token]);

  useEffect(() => {
    void reload();
  }, [reload]);

  // 下钻：拉单项目组合视图（与首屏同一只读投影——FR-M27 计数同源）
  const openDrill = useCallback(
    async (row: PortfolioRow) => {
      if (!token) {
        return;
      }
      setDrill(row);
      setDrillLoading(true);
      setDrillError(null);
      try {
        setDrill(await portfolioDetail(token, row.projectCode));
      } catch (cause: unknown) {
        setDrillError(
          cause instanceof AuthError || cause instanceof AuthNetworkError
            ? cause.message
            : '加载项目下钻详情失败，请稍后重试',
        );
      } finally {
        setDrillLoading(false);
      }
      // 逐项明细：审批待办按项目过滤（后端已补 projectCode 投影——同一只读投影）
      // 明细拉取失败不阻断详情展示（如实标记空明细，不伪造条目）
      try {
        const all = await pendingApprovals(token);
        setDrillItems(all.filter((item) => item.projectCode === row.projectCode));
      } catch {
        setDrillItems([]);
      }
    },
    [token],
  );

  const visible = useMemo(
    () => (filter === 'ALL' ? rows : rows.filter((row) => row.stage === filter)),
    [rows, filter],
  );

  // 统计卡与明细同源（禁另取口径——FR-M27「组合计数与逐项目明细一致」）
  const totals = useMemo(
    () => ({
      visibleProjects: rows.length,
      pendingApprovals: rows.reduce((sum, row) => sum + row.pendingApprovals, 0),
      openRisks: rows.reduce((sum, row) => sum + row.openRisks, 0),
    }),
    [rows],
  );

  return (
    <main className="portfolio-page">
      <header className="page-head">
        <Typography.Title level={3}>项目组合总览</Typography.Title>
        <Typography.Paragraph type="secondary">
          PM 视角跨项目一屏——所处阶段、待审批数、开放风险数与最近发布状态。
          {owner && ` 当前视图：${owner}`}
        </Typography.Paragraph>
      </header>

      {error && (
        <Alert
          type="error"
          showIcon
          title={error}
          closable
          onClose={() => setError(null)}
          className="portfolio-error"
        />
      )}

      <Space size="large" className="portfolio-stats" wrap>
        <Card variant="borderless">
          <Statistic title="可见项目" value={totals.visibleProjects} />
        </Card>
        <Card variant="borderless">
          <Statistic title="待审批" value={totals.pendingApprovals} />
        </Card>
        <Card variant="borderless">
          <Statistic title="开放风险" value={totals.openRisks} />
        </Card>
      </Space>

      <Space className="portfolio-filters">
        <span>阶段</span>
        <Select<StageFilter>
          value={filter}
          options={STAGE_FILTER_OPTIONS.map((option) => ({ value: option.value, label: option.label }))}
          onChange={(value) => setFilter(value)}
          style={{ width: 160 }}
          aria-label="阶段"
        />
        <Button onClick={() => void reload()} loading={loading}>
          刷新
        </Button>
      </Space>

      <Card variant="borderless">
        {visible.length === 0 && !loading ? (
          <Empty description="暂无可显示的项目" />
        ) : (
          <Table<PortfolioRow>
            rowKey={(row) => row.projectCode}
            dataSource={visible}
            loading={loading}
            pagination={false}
            columns={[
              { title: '项目', dataIndex: 'projectCode', key: 'projectCode' },
              { title: '所处阶段', dataIndex: 'stage', key: 'stage' },
              { title: '待审批', dataIndex: 'pendingApprovals', key: 'pendingApprovals' },
              { title: '开放风险', dataIndex: 'openRisks', key: 'openRisks' },
              {
                title: '最近发布',
                dataIndex: 'lastReleaseState',
                key: 'lastReleaseState',
                render: (value: string) => <Tag>{value}</Tag>,
              },
              {
                title: '操作',
                key: 'actions',
                render: (_value: unknown, row: PortfolioRow) => (
                  <Button
                    size="small"
                    aria-label={`下钻 ${row.projectCode}`}
                    onClick={() => void openDrill(row)}
                  >
                    下钻
                  </Button>
                ),
              },
            ]}
          />
        )}
      </Card>

      <Typography.Paragraph type="secondary" className="portfolio-note">
        汇总只读（不写业务表）；逐项目鉴权，无权限项目不出现且不进计数；组合计数与逐项目明细一致（FR-M27）。
      </Typography.Paragraph>
      <Drawer
        title="项目下钻"
        open={drill !== null}
        onClose={() => setDrill(null)}
        width={480}
        extra={
          drill && (
            <Link to="/approvals" className="ws-nav-link">
              前往我的审批
            </Link>
          )
        }
      >
        {drillError && (
          <Alert type="error" showIcon title={drillError} className="portfolio-error" />
        )}
        <Spin spinning={drillLoading}>
        <Descriptions column={1} size="small">
          <Descriptions.Item label="项目">{drill?.projectCode ?? ''}</Descriptions.Item>
          <Descriptions.Item label="所处阶段">{drill?.stage ?? ''}</Descriptions.Item>
          <Descriptions.Item label="待审批">{drill?.pendingApprovals ?? 0}</Descriptions.Item>
          <Descriptions.Item label="开放风险">{drill?.openRisks ?? 0}</Descriptions.Item>
          <Descriptions.Item label="最近发布">{drill?.lastReleaseState ?? ''}</Descriptions.Item>
        </Descriptions>
        </Spin>
        <Typography.Title level={5} style={{ marginTop: 24 }}>
          待审批与开放风险明细
        </Typography.Title>
        {drillItems.length === 0 ? (
          <Empty description="该项目暂无待审批明细" />
        ) : (
          <Table<PendingApproval>
            rowKey={(row) => `${row.source}:${row.approvalNo}`}
            dataSource={drillItems}
            pagination={false}
            size="small"
            columns={[
              { title: '事项', dataIndex: 'approvalNo', key: 'approvalNo' },
              {
                title: '类型',
                dataIndex: 'approvalType',
                key: 'approvalType',
                render: (value: string) => <Tag>{value}</Tag>,
              },
              {
                title: '等待',
                dataIndex: 'waitingHours',
                key: 'waitingHours',
                render: (value: number | null) =>
                  value === null ? '—' : `${value} 小时`,
              },
              {
                title: '入口',
                key: 'entry',
                render: () => (
                  <Link to="/approvals" className="ws-nav-link">
                    审批单
                  </Link>
                ),
              },
            ]}
          />
        )}
        <Typography.Paragraph type="secondary" className="portfolio-note">
          下钻明细与首屏计数同源（同一只读投影：后端审批待办按项目维度投影）；无真源字段显示「—」，不编造。
        </Typography.Paragraph>
      </Drawer>
    </main>
  );
}

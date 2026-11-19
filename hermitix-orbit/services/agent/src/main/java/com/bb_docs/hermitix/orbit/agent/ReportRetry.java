package com.bb_docs.hermitix.orbit.agent;

import java.util.Map;

/**
 * 平台**回传重试**（V2-4）：把执行结果 / 运维结果投给平台时，遇到**瞬时故障**
 * （连不上——典型是平台**重启窗口**；或 5xx）就**指数退避重试**。
 *
 * <p>为什么要它：回传丢了会让平台侧记录永远停在 RUNNING/PENDING——人看到的是一直转圈，
 * 只能人工重跑。重试把「平台短暂不可达」这类**自愈性故障**挡在执行机侧。</p>
 *
 * <p>与「非瞬时」的界限：**业务错误**（平台明确拒绝，如 `1004 执行不存在`）不重试——重试也不会成功。</p>
 */
final class ReportRetry {

    private static final System.Logger LOG = System.getLogger(ReportRetry.class.getName());
    /** 最多试几次、退避起始与上限（1s→2s→4s→8s→16s→30s，合计约 1 分钟，覆盖平台重启窗口）。 */
    private static final int ATTEMPTS = 6;
    private static final long BACKOFF_MS = 1_000;
    private static final long MAX_BACKOFF_MS = 30_000;

    private ReportRetry() {
    }

    /**
     * 投递一次 JSON 到 {@code path}：成功返回 true；**瞬时故障**指数退避重试到尽，
     * **业务 / 4xx** 立即放弃。
     */
    static boolean post(PlatformClient platform, String path, Map<String, ?> body) {
        long backoff = BACKOFF_MS;
        for (int attempt = 1; attempt <= ATTEMPTS; attempt++) {
            try {
                platform.post(path, body);
                if (attempt > 1) {
                    LOG.log(System.Logger.Level.INFO, "回传 {0} 第 {1} 次尝试成功", path, attempt);
                }
                return true;
            } catch (PlatformClient.AgentHttpError failure) {
                boolean transientFailure = isTransient(failure.status);
                if (!transientFailure || attempt == ATTEMPTS) {
                    LOG.log(System.Logger.Level.WARNING, "回传 {0} 放弃（第 {1} 次，{2}）：{3}",
                            path, attempt, transientFailure ? "重试已尽" : "非瞬时错误", failure.getMessage());
                    return false;
                }
                LOG.log(System.Logger.Level.WARNING, "回传 {0} 第 {1} 次失败（瞬时），{2}ms 后重试：{3}",
                        path, attempt, backoff, failure.getMessage());
                sleepBackoff(backoff);
                backoff = Math.min(backoff * 2, MAX_BACKOFF_MS);
            }
        }
        return false;
    }

    /** 是否值得重试：**连不上（status 0）或 5xx** 才算瞬时；4xx / 业务拒绝（code != 0）不算。 */
    static boolean isTransient(int httpStatus) {
        return httpStatus == 0 || httpStatus >= 500;
    }

    /** 退避等待（被中断即恢复中断位——交给上层收尾，不吞中断）。 */
    private static void sleepBackoff(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        }
    }
}

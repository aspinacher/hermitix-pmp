package com.bb_docs.hermitix.load.rendezvous;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 管理一组具名集合点。与 Go 版 {@code internal/rendezvous.Group} 对应。
 *
 * <p>引擎只建一个 Group（全体虚拟用户共享），所以集合点的计数范围是
 * "整个场景"——这正是集合点要的效果（跨用户会齐）。
 */
public final class Group {

    /** 无名集合点的键。 */
    public static final String DEFAULT_POINT_NAME = "__default__";

    /** 默认等待上限（毫秒），与 Go 的 NewGroup 一致。 */
    private static final long DEFAULT_TIMEOUT_MS = 30_000;

    private final Map<String, Point> points = new ConcurrentHashMap<>();
    private volatile long timeoutMs = DEFAULT_TIMEOUT_MS;

    /** 设置默认超时（对已创建的也生效）。 */
    public void setTimeout(long timeoutMs) {
        this.timeoutMs = timeoutMs;
        for (Point p : points.values()) {
            p.setTimeout(timeoutMs);
        }
    }

    /**
     * 在默认集合点等待，约定人数由调用方给出。
     *
     * <p><b>首次调用时创建并记住约定人数</b>；后续调用沿用同一人数——
     * 否则脚本里写的人数不一致时，集合点会在每次调用间反复重建，
     * 表现是"有时等到有时等不到"，极难排查。
     */
    public Point.Outcome waitDefault(int expected) {
        Point p = points.computeIfAbsent(DEFAULT_POINT_NAME,
                k -> new Point(expected, timeoutMs));
        return p.waitFor();
    }

    /** 取一个具名集合点，首次访问时创建。 */
    public Point get(String name, int expected) {
        return points.computeIfAbsent(name == null ? DEFAULT_POINT_NAME : name,
                k -> new Point(expected, timeoutMs));
    }

    /** 关闭全部集合点。场景结束时必须调，否则残留等待者会挂到进程退出。 */
    public void stopAll() {
        for (Point p : points.values()) {
            p.stop();
        }
    }

    /** 各集合点的统计快照，供终局报表展示。 */
    public Map<String, Stats> stats() {
        Map<String, Stats> out = new LinkedHashMap<>();
        for (Map.Entry<String, Point> e : points.entrySet()) {
            Point p = e.getValue();
            out.put(e.getKey(), new Stats(p.expected(), p.waiting(), p.timeouts()));
        }
        return out;
    }

    /** 超时总数（跨全部集合点）。0 表示每批都到齐了。 */
    public int totalTimeouts() {
        int n = 0;
        for (Point p : points.values()) {
            n += p.timeouts();
        }
        return n;
    }

    /** 单个集合点的统计快照。与 Go 的 {@code rendezvous.Stats} 对应。 */
    public record Stats(int expected, int waiting, int timeouts) {

        /** 可读形式（与 Go 的 Stats.String 同形状）。 */
        @Override
        public String toString() {
            return "约定 " + expected + " 人，在等 " + waiting + "，超时 " + timeouts + " 批";
        }
    }
}
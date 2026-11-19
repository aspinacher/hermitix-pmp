package com.bb_docs.hermitix.load.agent;

import com.bb_docs.hermitix.load.tdm.Client;
import com.bb_docs.hermitix.load.tdm.Queue;
import com.bb_docs.hermitix.load.tdm.Queue;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

/**
 * TDM 取数仓储：按数据集路由 + 每用户队列 + 租约归还 + 降级。
 *
 * <p>与 Go 版 {@code internal/agent} 的 tdmRepo / degradeTDM 对应。
 *
 * <p>三条不能妥协的语义：
 * <ol>
 *   <li><b>队列空时同步取一次</b>（slow path）：预取失败不能让它永久取不到
 *       数，否则症状是"参数一直是同一个值"而没有任何报错；</li>
 *   <li><b>TDM 取数延迟不计入 SUT 响应时间</b>（单独记）——混进去会让
 *       "取不到数"被误判成"SUT 慢"；</li>
 *   <li><b>租约必须归还</b>：不还的话 TDM 侧数据被占满，其他测试取不到。
 *       归还失败只记录不阻断（影响小于压测中断）。</li>
 * </ol>
 *
 * <p><b>降级</b>（{@code onUnavailable: degrade}）：TDM 不可用时改用本地
 * 兜底文件。{@code strict} 模式则在启动前 ping，不通就直接失败——
 * "以为是集中管理的数据，实际用的是本地旧文件"比直接失败更危险。
 */
final class TdmRepo {

    private static final Logger LOG = LoggerFactory.getLogger(TdmRepo.class);
    /** 一个数据集的装配：客户端 + 可选兜底文件。 */
    private static final class SetBinding {
        final Client client;
        /** degrade 的兜底取值（严格模式为 null）。 */
        final List<String> fallback;
        final String fallbackFile;

        SetBinding(Client client, List<String> fallback, String fallbackFile) {
            this.client = client;
            this.fallback = fallback;
            this.fallbackFile = fallbackFile;
        }
    }

    private final Map<String, SetBinding> sets = new ConcurrentHashMap<>();
    /** queues[userID][set]。 */
    private final Map<Integer, Map<String, Queue>> queues = new ConcurrentHashMap<>();
    /** leases[userID][set]。 */
    private final Map<Integer, Map<String, String>> leases = new ConcurrentHashMap<>();

    /** 取数统计（取后清零，理由见 snapshot）。 */
    private final AtomicInteger fetchTotal = new AtomicInteger();
    private final AtomicInteger errorTotal = new AtomicInteger();
    private final AtomicInteger queueDepth = new AtomicInteger();
    private final com.bb_docs.hermitix.load.metrics.LatencyStat fetchLatency =
            new com.bb_docs.hermitix.load.metrics.LatencyStat();

    /** 降级到本地文件的次数（"TDM 不可用"的证据）。 */
    private final AtomicInteger degraded = new AtomicInteger();
    /** 兜底文件的每用户游标。 */
    private final Map<Integer, Map<String, Integer>> fallbackCursor =
            new ConcurrentHashMap<>();
    /** 已降级过的数据集（提示只出一次）。 */
    private final java.util.Set<String> degradedSets =
            java.util.concurrent.ConcurrentHashMap.newKeySet();

    /**
     * 装配一个数据集的 TDM 连接。
     *
     * @param fallbackFile degrade 模式的兜底文件（相对场景目录）；strict 传 null
     */
    void bind(String set, String endpoint, String space, String token,
              int timeoutMs, Path scenarioDir, String fallbackFile) {
        Client c = new Client(endpoint, space, token, timeoutMs);
        List<String> fb = null;
        if (fallbackFile != null && !fallbackFile.isEmpty()) {
            Path p = Paths.get(fallbackFile);
            if (!p.isAbsolute() && scenarioDir != null) {
                p = scenarioDir.resolve(fallbackFile);
            }
            try {
                // 只用 .dat 解析:与 Go 的 degradeTDM(它调 ParseDatFile)一致。
                // 我一开始还支持了 .csv,但那是多余的扩展——两版对同一个
                // 兜底文件的解释不同就是行为分叉。
                fb = com.bb_docs.hermitix.load.params.ParseDat.parse(
                        Files.readString(p, StandardCharsets.UTF_8));
            } catch (IOException e) {
                throw new IllegalStateException(
                        "读取 TDM 兜底文件失败: " + p + " — " + e.getMessage(), e);
            }
        }
        if (fallbackFile != null && !fallbackFile.isEmpty()
                && (fb == null || fb.isEmpty())) {
            // 启动期就失败:degrade 的全部意义是"TDM 挂了还有数据可用",
            // 文件没有有效取值等于这条保险是空的——等压测中途才发现,
            // 那时候已经丢了一批指标。
            throw new IllegalStateException(
                    "degrade 兜底文件 " + fallbackFile + " 无有效取值");
        }
        sets.put(set, new SetBinding(c, fb, fallbackFile));
    }

    /** strict 模式的启动预检：任一连不通就报错（不静默降级）。 */
    void preflight() {
        for (var e : sets.entrySet()) {
            try {
                e.getValue().client.ping();
            } catch (IOException ex) {
                throw new IllegalStateException(
                        "TDM 数据集中 " + e.getKey() + " 不可达（onUnavailable=strict）: "
                                + ex.getMessage()
                                + "。改 onUnavailable=degrade + fallbackFile 可改用本地兜底",
                        ex);
            }
        }
    }

    /**
     * 取一条数据。
     *
     * <p>队列空时同步取一次（slow path）——预取失败不该让参数永久取不到。
     */
    Map<String, String> acquire(int userId, String set) {
        SetBinding b = sets.get(set);
        if (b == null) {
            throw new IllegalStateException("数据集 " + set + " 未配置 TDM 连接参数");
        }

        Queue q = queueFor(userId, set);
        Client.Record rec = q.take();
        if (rec != null) {
            countFetch(q.depth(), 0); // 命中预取队列，不走网络
            return rec.values();
        }

        // 慢路径：真走一次网络。延迟单独记——TDM 取数延迟不计入 SUT
        // 响应时间，混进去会让"取不到数"被误判成"SUT 慢"。
        long t0 = System.nanoTime();
        try {
            Client.AcquireResult resp = b.client.acquire(set, 1, userId);
            if (resp.records().isEmpty()) {
                errorTotal.incrementAndGet();
                throw new IllegalStateException("TDM 数据集 " + set + " 返回空");
            }
            rememberLease(userId, set, resp.leaseId());
            countFetch(queueFor(userId, set).depth(),
                    (System.nanoTime() - t0) / 1000.0); // 微秒 → 毫秒在 countFetch 里做
            return resp.records().get(0).values();
        } catch (IOException e) {
            errorTotal.incrementAndGet();
            // 降级：TDM 不可用时改用本地兜底文件（若配了）
            if (b.fallback != null && !b.fallback.isEmpty()) {
                degraded.incrementAndGet();
                return takeFallback(userId, set, b.fallback);
            }
            throw new IllegalStateException("TDM 取数失败: " + e.getMessage(), e);
        }
    }

    /** 预取一批。返回错误由调用方决定——但不该静默（静默的症状是"配了像没配"）。 */
    void prefetch(int userId, String set, int count) {
        SetBinding b = sets.get(set);
        if (b == null) {
            throw new IllegalStateException("数据集 " + set + " 未配置 TDM 连接参数");
        }
        if (count <= 0) {
            throw new IllegalStateException("预取条数必须大于 0，实得 " + count);
        }
        try {
            Client.AcquireResult resp = b.client.acquire(set, count, userId);
            if (resp.records().isEmpty()) {
                throw new IllegalStateException("TDM 数据集 " + set + " 返回空");
            }
            Queue q = queueFor(userId, set);
            q.fill(resp.records(), resp.leaseId());
            rememberLease(userId, set, resp.leaseId());
        } catch (IOException e) {
            if (b.fallback != null && !b.fallback.isEmpty()) {
                degraded.incrementAndGet();
                return; // 兜底在 acquire 里生效
            }
            throw new IllegalStateException("TDM 预取失败: " + e.getMessage(), e);
        }
    }

    /** 归还某用户在某数据集上的租约。 */
    void release(int userId, String set) {
        SetBinding b = sets.get(set);
        if (b == null) {
            return;
        }
        Map<String, String> per = leases.get(userId);
        String lease = per == null ? null : per.remove(set);
        if (lease == null || lease.isEmpty()) {
            return;
        }
        try {
            b.client.release(lease);
        } catch (IOException e) {
            // 归还失败只记录不阻断:影响小于压测中断。
            LOG.warn("TDM 租约归还失败（{}）: {}", set, e.getMessage());
        }
    }

    /** 归还某用户在所有数据集上的租约。虚拟用户结束时调用。 */
    void releaseUser(int userId) {
        Map<String, String> per = leases.remove(userId);
        queues.remove(userId);
        fallbackCursor.remove(userId);
        if (per == null) {
            return;
        }
        for (String set : new ArrayList<>(per.keySet())) {
            SetBinding b = sets.get(set);
            String lease = per.get(set);
            if (b != null && lease != null && !lease.isEmpty()) {
                try {
                    b.client.release(lease);
                } catch (IOException e) {
                    LOG.warn("TDM 租约归还失败（{}）: {}", set, e.getMessage());
                }
            }
        }
    }

    /**
     * 取出累计统计供当轮 bucket 使用。
     *
     * <p>计数器<b>取后清零</b>：不清的话下一轮会把同一批数字再报一次，
     * 而 reporter 侧是累加的，报表会翻倍。QueueDepth 不清——它是瞬时值。
     */
    int[] snapshot() {
        return new int[]{
                fetchTotal.getAndSet(0),
                errorTotal.getAndSet(0),
                queueDepth.get(),
                degraded.get(),
        };
    }

    double fetchLatencyAvgMs() {
        return fetchLatency.avgMs();
    }

    private Queue queueFor(int userId, String set) {
        Map<String, Queue> per = queues.computeIfAbsent(userId,
                k -> new ConcurrentHashMap<>());
        return per.computeIfAbsent(set, k -> new Queue());
    }

    private void rememberLease(int userId, String set, String lease) {
        if (lease == null || lease.isEmpty()) {
            return;
        }
        leases.computeIfAbsent(userId, k -> new ConcurrentHashMap<>()).put(set, lease);
    }

    private void countFetch(int depth, double latencyUs) {
        fetchTotal.incrementAndGet();
        queueDepth.set(depth); // 瞬时值:取最新,不累加
        if (latencyUs > 0) {
            fetchLatency.add(latencyUs / 1000.0);
        }
    }

    /** 从兜底文件按用户游标取值（循环取）。 */
    private Map<String, String> takeFallback(int userId, String set, List<String> values) {
        // 降级提示只出一次:每次都打的话,TDM 整个不可用时每秒上百条相同的
        // "已降级"会把真实输出埋掉(Go 的 noteDegraded 同一条理由)。
        if (degradedSets.add(set)) {
            LOG.info("TDM 数据集 {} 不可用，已降级到本地兜底文件（后续不再重复提示）", set);
        }
        Map<String, Integer> per = fallbackCursor.computeIfAbsent(userId,
                k -> new ConcurrentHashMap<>());
        int idx = per.getOrDefault(set, 0);
        per.put(set, idx + 1);
        String v = values.get(idx % values.size());
        // 单字段包装：兜底文件一行一个值，而 TDM 记录是多字段的 map。
        // 用 "value" 这个**约定键名**（与 Go 的 degradeTDM 一致）——
        // 键名不一致的话脚本在 strict 与 degrade 两种模式下取不到同一个字段。
        Map<String, String> out = new HashMap<>();
        out.put("value", v);
        return out;
    }

    /** 诊断：配了哪些数据集。 */
    java.util.Set<String> sets() {
        return sets.keySet();
    }
}

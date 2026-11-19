package com.bb_docs.hermitix.load.store;

import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

import com.bb_docs.hermitix.load.json.Json;
import com.zaxxer.hikari.HikariDataSource;

import org.apache.ibatis.session.SqlSession;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 运行史存储服务（P2 数据层，schema hermitix_load，统一规范 §1#6/§5）。
 *
 * <p><b>配置来源</b>：环境变量 {@code HERMITIX_LOAD_DB_URL/_USER/_PASSWORD}
 * （或同名小写系统属性 {@code hermitix.load.db.url/...}）。URL 缺省时
 * <b>存储层整体停用</b>——引擎与文件产物(out/)照常工作，落库是增强项
 * 不是依赖项。
 *
 * <p><b>失败语义</b>：落库失败只告警不抛——压测产物（终局报表/summary）
 * 在文件侧已完整，DB 不可用不能拖垮引擎（与 TDM degrade 同一条哲学）。
 */
public final class RunStore {

    private static final Logger LOG = LoggerFactory.getLogger(RunStore.class);

    private final StoreConfig cfg;
    private volatile HikariDataSource ds;
    private final AtomicBoolean migrated = new AtomicBoolean(false);

    private RunStore(StoreConfig cfg) {
        this.cfg = cfg;
    }

    /** 停用实例（测试与未配置路径共用）。 */
    public static RunStore disabled() {
        return new RunStore(null);
    }
    /** 从环境/系统属性装配；URL 未配置时返回停用实例（enabled()==false）。 */
    public static RunStore get() {
        String url = env("HERMITIX_LOAD_DB_URL", "hermitix.load.db.url");
        if (url == null || url.isBlank()) {
            return new RunStore(null);
        }
        String user = env("HERMITIX_LOAD_DB_USER", "hermitix.load.db.user");
        String pass = env("HERMITIX_LOAD_DB_PASSWORD", "hermitix.load.db.password");
        return new RunStore(StoreConfig.of(url, user == null ? "" : user,
                pass == null ? "" : pass));
    }

    private static String env(String key, String prop) {
        String v = System.getenv(key);
        return v != null && !v.isBlank() ? v : System.getProperty(prop);
    }

    public boolean enabled() {
        return cfg != null;
    }

    /**
     * 一轮压测结束后落一条运行史（最佳努力）。summary 为引擎终局摘要
     * JSON（{@code Runner.lastSummaryJson()}），字段解析失败不影响落库
     * 其余字段。
     */
    public void recordFromExit(String scenario, int exitCode) {
        if (cfg == null) {
            return;
        }
        try {
            ensureStarted();
            Map<String, Object> sum = parseSummary();
            long now = System.currentTimeMillis();
            double elapsed = num(sum, "elapsedSec");
            // 迭代/TPS/错误率在 summary 的 total 子对象下(elapsedSec 在顶层)。
            Map<String, Object> total = sum.get("total") instanceof Map<?, ?> tt
                    ? (Map<String, Object>) tt : Map.of();
            RunRecordInsert in = new RunRecordInsert(
                    scenario,
                    java.time.Instant.ofEpochMilli(now)
                            .minusMillis((long) (elapsed * 1000)),
                    elapsed,
                    (long) num(total, "iterations"),
                    num(total, "tps"),
                    num(total, "errorRate"),
                    exitCode,
                    RunnerSummary.raw());
            try (SqlSession session = factory().openSession(true)) {
                session.getMapper(RunRecordMapper.class).insert(in);
            }
            LOG.info("运行史已落库: {}（迭代 {}，id {}）", scenario,
                    (long) num(total, "iterations"), in.getId());
        } catch (Exception e) {
            LOG.warn("运行史落库失败(不影响压测产物): {}", String.valueOf(e));
        }
    }

    /** 便捷入口:场景名从终局摘要里取(summary.scenario;serve 路径只有文件路径)。 */
    public void recordFromExit(int exitCode) {
        Map<String, Object> sum = parseSummary();
        Object sc = sum.get("scenario");
        recordFromExit(sc == null ? "未知" : String.valueOf(sc), exitCode);
    }

    /** 最近 N 条运行史（新→旧）；未配置 DB 时返回空列表。 */
    public List<RunRecord> recent(int limit) {
        if (cfg == null) {
            return List.of();
        }
        try {
            ensureStarted();
            try (SqlSession session = factory().openSession(true)) {
                return session.getMapper(RunRecordMapper.class).recent(limit);
            }
        } catch (Exception e) {
            LOG.warn("运行史查询失败: {}", String.valueOf(e));
            return List.of();
        }
    }

    // ---- 内部 ----

    private org.apache.ibatis.session.SqlSessionFactory factory() {
        return StoreSessions.factory(cfg, ds());
    }

    private synchronized HikariDataSource ds() {
        if (ds == null) {
            ds = StoreDataSources.create(cfg);
        }
        return ds;
    }

    private void ensureStarted() {
        if (migrated.compareAndSet(false, true)) {
            var result = SchemaMigrator.migrate(ds());
            LOG.info("store 迁移完成: hermitix_load,执行 {} 个脚本",
                    result.migrationsExecuted);
        }
    }

    private static Map<String, Object> parseSummary() {
        try {
            String raw = RunnerSummary.raw();
            if (raw == null || raw.isBlank()) {
                return Map.of();
            }
            Object v = Json.parse(raw);
            return v instanceof Map<?, ?> m ? (Map<String, Object>) m : Map.of();
        } catch (RuntimeException e) {
            return Map.of();
        }
    }

    private static double num(Map<String, Object> m, String key) {
        Object v = m.get(key);
        return v instanceof Number n ? n.doubleValue() : 0;
    }

    /** 终局摘要的取数口(解耦 Runner 静态引用,测试可替换)。 */
    static final class RunnerSummary {
        private static volatile java.util.function.Supplier<String> source =
                com.bb_docs.hermitix.load.agent.Runner::lastSummaryJson;

        static String raw() {
            return source.get();
        }
    }
}

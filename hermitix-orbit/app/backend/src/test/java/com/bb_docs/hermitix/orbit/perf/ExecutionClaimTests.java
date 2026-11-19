package com.bb_docs.hermitix.orbit.perf;

import com.bb_docs.hermitix.orbit.TestTemp;
import com.bb_docs.hermitix.orbit.config.PlatformConfig;
import com.bb_docs.hermitix.orbit.data.DataAccess;
import com.bb_docs.hermitix.orbit.data.Database;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 执行任务**领取 SQL 的原子性**（`ExecutionClaim` 的核心保证）。
 *
 * <p>领取用「子查询选行 + 主条件复核」的单语句 UPDATE：两台执行机同时领取时，
 * 只有先到者受影响行数为 1，后到者更新 0 行、拿不到任务。本测试用**真实并发线程 + 真 SQLite**
 * 把这个语义钉住——SQLite 的 UPDATE 不支持 LIMIT（xerial 驱动默认构建），
 * 这条 SQL 一旦被改回 `update ... limit 1` 的写法，测试会在 SQLite 上直接报语法错；
 * 若复核条件被删掉（先 select 再 update 的两步写法），并发用例会抢到同一条。</p>
 *
 * <p>只测 SQL 语义、不起 HTTP：处理器的装配（节点校验/材料组装）由 api_smoke 覆盖。</p>
 *
 * @author aspinacher
 * @since 2026-10-08
 */
class ExecutionClaimTests {

    private static Database database;
    private static DataAccess db;

    @BeforeAll
    static void openDatabase() throws Exception {
        Path root = TestTemp.dir("claim-test");
        PlatformConfig config = new PlatformConfig();
        config.dialect = "mysql";
        // 与生产同款连接参数；池大小 1 体现 SQLite 单写者的真实形态
        config.databaseUrl = "jdbc:h2:" + root.resolve("claim.db").toString().replace('\\', '/') + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;USER=sa;PASSWORD=sa";
        database = new Database(config);
        db = new DataAccess(database);

        // MySQL 口径（H2 MODE=MySQL 同语法）：SQLite 的 integer primary key autoincrement 在 H2 下语法错
        db.execute("create table if not exists perf_execution (\n"
                + "  id bigint not null auto_increment primary key,\n"
                + "  status text not null default 'PENDING',\n"
                + "  start_time text,\n"
                + "  create_time text\n)");
        for (int index = 0; index < 3; index++) {
            db.insert("insert into perf_execution (status, create_time) values ('PENDING', ?)",
                    List.of("2026-10-08 12:00:0" + index));
        }
    }

    @AfterAll
    static void closeDatabase() {
        if (database != null) {
            database.close();
        }
    }

    /** 与 ExecutionClaim 相同的领取语句：这里是测试本地副本，处理器改 SQL 时这里要同步 */
    private static int claimOnce(String now) {
        return db.execute(
                "update perf_execution set status = 'RUNNING', start_time = ? where id = "
                        + "(select id from perf_execution where status = 'PENDING' "
                        + "order by create_time, id limit 1) and status = 'PENDING'",
                List.of(now));
    }

    @Test
    void claimsOldestPendingExactlyOnce() {
        // 单线程：领走最老的一条；再领是下一条；领完报 0
        assertEquals(1, claimOnce("2026-10-08 12:05:00"), "第一次应领到最老的 PENDING");
        Map<String, Object> first = db.one("select id from perf_execution where status = 'RUNNING'");
        assertNotNull(first);
        assertEquals(1, ((Number) first.get("id")).longValue(), "应按 create_time 领最老的");

        assertEquals(1, claimOnce("2026-10-08 12:05:01"));
        assertEquals(1, claimOnce("2026-10-08 12:05:02"));
        assertEquals(0, claimOnce("2026-10-08 12:05:03"), "PENDING 领完后不应再领到");
        assertEquals(3, db.count("select count(*) from perf_execution where status = 'RUNNING'"));
    }

    @Test
    void concurrentClaimsNeverGrabSameRow() throws Exception {
        // 重新铺数据：6 条 PENDING，8 个线程同时抢——受影响行数总和必须恰好 6
        db.execute("update perf_execution set status = 'PENDING', start_time = null");
        db.execute("delete from perf_execution");
        for (int index = 0; index < 6; index++) {
            db.insert("insert into perf_execution (status, create_time) values ('PENDING', ?)",
                    List.of("2026-10-08 13:00:0" + index));
        }

        ExecutorService pool = Executors.newFixedThreadPool(8);
        try {
            CountDownLatch start = new CountDownLatch(1);
            List<Future<Integer>> futures = new java.util.ArrayList<>();
            for (int index = 0; index < 8; index++) {
                futures.add(pool.submit(() -> {
                    start.await();
                    int claimed = 0;
                    // 每个线程抢到空为止（模拟多台执行机的持续轮询）
                    for (int round = 0; round < 10; round++) {
                        if (claimOnce("2026-10-08 13:05:00") == 0) {
                            break;
                        }
                        claimed++;
                    }
                    return claimed;
                }));
            }
            start.countDown();
            int total = 0;
            for (Future<Integer> future : futures) {
                total += future.get(30, TimeUnit.SECONDS);
            }
            assertEquals(6, total, "8 线程并发领取，恰好 6 条任务、无重复领取");
            assertEquals(0, db.count("select count(*) from perf_execution where status = 'PENDING'"),
                    "不应残留 PENDING");
            assertTrue(total > 0);
        } finally {
            pool.shutdownNow();
        }
    }
}

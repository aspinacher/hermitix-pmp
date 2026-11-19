package com.bb_docs.hermitix.orbit.plugin;

import com.bb_docs.hermitix.orbit.TestTemp;
import com.bb_docs.hermitix.orbit.config.PlatformConfig;
import com.bb_docs.hermitix.orbit.data.DataAccess;
import com.bb_docs.hermitix.orbit.data.Database;
import com.bb_docs.hermitix.orbit.data.SqlCatalog;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 调度器**租约**（H-19 集群）：多实例部署时，同一时刻只有一个实例持有租约、才跑定时任务。
 *
 * <p>用真 SQLite 跑真 SQL（`kernel.schedulerLease.*`），钉住「互斥 / 续租 / 过期接管」三条语义——
 * 这正是「多实例不重复触发」的依据。</p>
 */
class SchedulerLeaseTests {

    private static Database database;
    private static DataAccess db;

    @BeforeAll
    static void openDatabase() throws Exception {
        // 内核 SQL 目录是全局的：已有（其它测试装载过）则直接用，避免重复 key
        if (!SqlCatalog.keys().contains("kernel.schedulerLease.acquire")) {
            try (InputStream in = SchedulerLeaseTests.class.getResourceAsStream("/db/sql/kernel.sql")) {
                SqlCatalog.loadText("kernel", new String(in.readAllBytes(), StandardCharsets.UTF_8));
            }
        }
        Path root = TestTemp.dir("scheduler-lease-test");
        PlatformConfig config = new PlatformConfig();
        config.dialect = "mysql";
        config.databaseUrl = "jdbc:h2:" + root.resolve("lease.db").toString().replace('\\', '/') + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;USER=sa;PASSWORD=sa";
        database = new Database(config);
        db = new DataAccess(database);
        db.execute("create table if not exists sys_scheduler_lease "
                + "(name text primary key, owner text, expire_time text)");
    }

    @AfterAll
    static void closeDatabase() {
        if (database != null) {
            database.close();
        }
    }

    @BeforeEach
    void clearLease() {
        db.execute("delete from sys_scheduler_lease");
    }

    /** 同一时刻只有一个持有者：B 抢不到，A 可续租。 */
    @Test
    void onlyOneHolderAtATime() {
        Instant t = Instant.now();
        assertTrue(TaskScheduler.acquireLease(db, "A", t), "A 首次应抢到租约");
        assertFalse(TaskScheduler.acquireLease(db, "B", t), "B 在 A 持有期内抢不到");
        assertTrue(TaskScheduler.acquireLease(db, "A", t.plusSeconds(10)), "A 续租应成功");
        assertFalse(TaskScheduler.acquireLease(db, "B", t.plusSeconds(10)), "B 仍抢不到");
    }

    /** 租约过期后可被别的实例接管（原持有者失去）。 */
    @Test
    void expiredLeaseCanBeStolen() {
        Instant t = Instant.now();
        assertTrue(TaskScheduler.acquireLease(db, "A", t));
        assertTrue(TaskScheduler.acquireLease(db, "B", t.plusSeconds(120)), "租约过期后 B 可接管");
        assertFalse(TaskScheduler.acquireLease(db, "A", t.plusSeconds(120)), "A 已失去租约");
    }
}

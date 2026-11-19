package com.bb_docs.hermitix.load.store;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.apache.ibatis.session.SqlSession;
import org.apache.ibatis.session.SqlSessionFactory;
import org.junit.jupiter.api.Test;

import com.zaxxer.hikari.HikariDataSource;

/**
 * 双轨验证：Flyway 迁移 + MyBatis XML mapper + HikariCP 在 h2(MODE=MySQL) 上全链真实跑通
 * （与 hermitix-seed 同一套纪律）。MySQL 真库路径在 P2 功能验证用 docker mysql:8.4 实测。
 */
class RunStoreMyBatisTest {

    private static final String H2_URL =
            "jdbc:h2:mem:loadstore;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1";

    @Test
    void flywayMybatisRoundtripOnH2InMysqlMode() {
        StoreConfig cfg = StoreConfig.of(H2_URL, "sa", "");
        HikariDataSource ds = StoreDataSources.create(cfg);
        try {
            assertEquals(1, SchemaMigrator.migrate(ds).migrationsExecuted, "V1 应执行一次");

            SqlSessionFactory factory = StoreSessions.factory(cfg, ds);
            try (SqlSession session = factory.openSession(true)) {
                RunRecordMapper mapper = session.getMapper(RunRecordMapper.class);
                RunRecordInsert in = new RunRecordInsert(
                        "冒烟场景", java.time.Instant.ofEpochMilli(System.currentTimeMillis() - 5_000),
                        5.0, 1234, 246.8, 0.0, 0,
                        "{\"iterations\":1234,\"tps\":246.8}");
                assertEquals(1, mapper.insert(in));
                assertNotNull(in.getId(), "自增 id 应回填");

                RunRecordInsert in2 = new RunRecordInsert(
                        "另一场景", java.time.Instant.ofEpochMilli(System.currentTimeMillis() - 1_000),
                        1.0, 77, 77.0, 0.02, 2, null);
                assertEquals(1, mapper.insert(in2));

                List<RunRecord> recent = mapper.recent(10);
                assertEquals(2, recent.size(), "应有两条运行史");
                assertEquals("另一场景", recent.get(0).scenario(), "新→旧排序");
                assertEquals(2, recent.get(0).exitCode());
                assertEquals("冒烟场景", recent.get(1).scenario());
                assertEquals(1234, recent.get(1).iterations());
                assertEquals(0.02, recent.get(0).errorRate(), 1e-9);
                assertEquals(2, mapper.count());
            }
        } finally {
            ds.close();
        }
    }

    @Test
    void runStoreDisabledWithoutConfig() {
        // 未配置 DB URL:enabled=false,recent 返回空,record 是 no-op(不抛)。
        RunStore disabled = RunStore.disabled();
        assertTrue(!disabled.enabled());
        assertTrue(disabled.recent(5).isEmpty());
        disabled.recordFromExit("无库场景", 0);
    }

    @Test
    void configRejectsBlankUrlAndDefaultsPoolSize() {
        assertThrows(IllegalArgumentException.class, () -> StoreConfig.of(" ", "sa", ""));
        assertEquals(4, StoreConfig.of("jdbc:mysql://localhost:3306/hermitix_load", "root", "").maxPoolSize());
    }
}

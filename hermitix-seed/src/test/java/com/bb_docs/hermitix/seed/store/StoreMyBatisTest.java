package com.bb_docs.hermitix.seed.store;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.math.BigDecimal;
import java.time.LocalDate;

import org.apache.ibatis.session.SqlSession;
import org.apache.ibatis.session.SqlSessionFactory;
import org.junit.jupiter.api.Test;

import com.zaxxer.hikari.HikariDataSource;

/**
 * 双轨验证：Flyway 迁移 + MyBatis XML mapper + HikariCP 在 h2(MODE=MySQL) 上全链真实跑通。
 * MySQL 真库路径按统一规范 §11 留 P2（Testcontainers 方案标注）；驱动 runtime 作用域已就位。
 */
class StoreMyBatisTest {

    private static final String H2_URL =
            "jdbc:h2:mem:seedstore;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1";

    @Test
    void flywayMybatisRoundtripOnH2InMysqlMode() {
        StoreConfig cfg = StoreConfig.of(H2_URL, "sa", "");
        HikariDataSource ds = StoreDataSources.create(cfg);
        try {
            assertEquals(1, SchemaMigrator.migrate(ds).migrationsExecuted, "V1 应执行一次");

            SqlSessionFactory factory = StoreSessions.factory(cfg, ds);
            try (SqlSession session = factory.openSession(true)) {
                CustomerMapper mapper = session.getMapper(CustomerMapper.class);
                CustomerInsert in = new CustomerInsert("C0001", "客户甲",
                        new BigDecimal("100.55"), LocalDate.of(2026, 1, 15));
                assertEquals(1, mapper.insert(in));
                // P1 遗留观察项：XML 补 useGeneratedKeys/keyProperty 后，自增 id 必须回填进参数载体
                assertNotNull(in.id(), "自增 id 应回填");
                Customer out = mapper.byCustNo("C0001");
                assertEquals("客户甲", out.name());
                assertEquals(in.id(), out.id(), "回填 id 应与库中主键一致");
                assertEquals(0, in.amount().compareTo(out.amount()));
                assertEquals(in.openDate(), out.openDate());
                assertEquals(1, mapper.count());
            }
        } finally {
            ds.close();
        }
    }

    @Test
    void configRejectsBlankUrlAndDefaultsPoolSize() {
        assertThrows(IllegalArgumentException.class, () -> StoreConfig.of(" ", "sa", ""));
        assertEquals(4, StoreConfig.of("jdbc:mysql://localhost:3306/hermitix_seed", "root", "").maxPoolSize());
    }
}

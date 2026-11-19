package com.bb_docs.hermitix.seed.store;

import javax.sql.DataSource;

import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.output.MigrateResult;

/**
 * schema 迁移入口（统一规范 §5：一律 Flyway，V1..Vn 追加不改历史）。
 * 迁移脚本在 {@code classpath:db/migration}；生产目标 schema=hermitix_seed（MySQL8），
 * 测试走 h2(MODE=MySQL) 验证同一套脚本。
 */
public final class SchemaMigrator {

    private SchemaMigrator() {
    }

    /** 执行迁移；幂等，已是最新时为无操作。返回迁移结果（含 migrationsExecuted 计数）。 */
    public static MigrateResult migrate(DataSource dataSource) {
        return Flyway.configure()
                .dataSource(dataSource)
                .locations("classpath:db/migration")
                .baselineOnMigrate(true)
                .load()
                .migrate();
    }
}

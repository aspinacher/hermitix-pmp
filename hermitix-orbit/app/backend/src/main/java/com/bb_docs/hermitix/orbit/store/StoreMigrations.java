package com.bb_docs.hermitix.orbit.store;

import javax.sql.DataSource;

import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.output.MigrateResult;

/**
 * 内核 schema 迁移（统一规范 §5：一律 Flyway，V1..Vn 追加不改历史）。
 *
 * <p>脚本在 {@code classpath:db/migration}（{@code V1__hermitix_orbit_baseline.sql} 起）；
 * 目标 schema = DB_URL 指向的库（钦定 {@code hermitix_orbit}）。
 * {@code baselineOnMigrate(true)}：存量 MySQL 部署（compose 时代经 runScript 建表、无迁移史）
 * 首次接入时自动基线到 V1——表保留、不重建；新库则正常执行 V1..Vn。</p>
 *
 * <p><b>h2 测试轨不走本类</b>：Flyway 的 H2 解析器不认 MySQL 方言尾巴
 * （{@code INSERT IGNORE} / {@code ENGINE=InnoDB}），测试路径由
 * {@code SchemaInitializer} 直接执行同一份 V1 脚本（双方言等价校准）。</p>
 */
public final class StoreMigrations {

    private StoreMigrations() {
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

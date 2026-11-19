-- hermitix_load 初始 schema（统一规范 §2：utf8mb4 / InnoDB / 审计列 created_at/updated_at）
-- 运行史索引：引擎每轮终局落一条（RunStore 最佳努力）；文件产物 out/ 仍是权威明细。
CREATE TABLE run_records (
    id          BIGINT       NOT NULL AUTO_INCREMENT,
    scenario    VARCHAR(256) NOT NULL,
    started_at  TIMESTAMP    NOT NULL,
    elapsed_sec DOUBLE       NOT NULL DEFAULT 0,
    iterations  BIGINT       NOT NULL DEFAULT 0,
    tps         DOUBLE       NOT NULL DEFAULT 0,
    error_rate  DOUBLE       NOT NULL DEFAULT 0,
    exit_code   INT          NOT NULL DEFAULT 0,
    summary     TEXT         NULL,
    created_at  TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at  TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4;

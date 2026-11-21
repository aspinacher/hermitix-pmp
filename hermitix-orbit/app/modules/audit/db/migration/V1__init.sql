-- 审计日志插件（MySQL 方言）。
-- 请求级操作留痕：写入口随后端统一中间件落地，本插件当前只建表与查询。

create table if not exists audit_log (
    id          bigint       not null auto_increment,
    username    varchar(64),
    module      varchar(64),
    action      varchar(128),
    method      varchar(16),
    uri         varchar(512),
    ip          varchar(64),
    -- 0/1 表示成功与否；失败记录用于排查越权与登录爆破
    success     tinyint,
    duration_ms bigint,
    detail      text,
    create_time datetime(6),
    primary key (id),
    key idx_audit_log_create_time (create_time)
) engine = InnoDB;

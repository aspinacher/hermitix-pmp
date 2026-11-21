-- 报告聚合插件（MySQL 方言）。
-- 脚本只用参数化 SQL 访问这些表；表名/列名是插件自己的约定，与其它插件无关。
--
-- 工作空间隔离：报告属于某个项目（project_id）与某个工作空间工作类型（work_type）。

create table if not exists report (
    id           bigint       not null auto_increment,
    project_id   bigint       not null,
    work_type    varchar(32)  not null,
    plan_id      bigint,
    plan_name    varchar(200),
    execution_id varchar(64),
    status       varchar(32),
    total        int          not null default 0,
    passed       int          not null default 0,
    failed       int          not null default 0,
    skipped      int          not null default 0,
    pass_rate    double,
    trigger_type varchar(32),
    start_time   datetime(6),
    end_time     datetime(6),
    duration_ms  bigint,
    primary key (id),
    key idx_report_scope (project_id, work_type),
    key idx_report_plan (plan_id)
) engine = InnoDB;

create table if not exists report_case_result (
    id          bigint      not null auto_increment,
    report_id   bigint      not null,
    case_id     bigint,
    case_name   varchar(200),
    status      varchar(32),
    duration_ms bigint,
    message     varchar(1000),
    primary key (id),
    key idx_report_case_result_report (report_id)
) engine = InnoDB;

-- 报告的**软删 / 归档**（扩展表，守「建表只建不改」）：一份报告一行。
create table if not exists report_ext (
    report_id   bigint not null,
    is_deleted  tinyint not null default 0,
    archived    tinyint not null default 0,
    update_time datetime(6),
    primary key (report_id)
) engine = InnoDB;

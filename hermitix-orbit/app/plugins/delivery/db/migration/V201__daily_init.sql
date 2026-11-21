-- 工作汇报插件（MySQL 方言）。
-- 日报 / 周报 / 月报：项目级（project_id + work_type），按周期记录「完成 / 计划 / 风险」。

create table if not exists daily_report (
    id          bigint       not null auto_increment,
    project_id  bigint       not null,
    work_type   varchar(32)  not null,
    -- DAILY（日报）/ WEEKLY（周报）/ MONTHLY（月报）
    kind        varchar(16)  not null default 'DAILY',
    -- 周期标识：日报 = 2026-10-13；周报 = 2026-W42；月报 = 2026-10
    period      varchar(16)  not null,
    title       varchar(255) not null,
    done        longtext,
    plan        longtext,
    risk        longtext,
    content     longtext,
    author      varchar(64),
    create_time datetime(6),
    update_time datetime(6),
    is_deleted  tinyint      not null default 0,
    primary key (id),
    key idx_daily_report_scope (project_id, work_type, kind, period)
) engine = InnoDB;

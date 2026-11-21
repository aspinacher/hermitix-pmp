-- 计划管理插件（MySQL 方言）。
-- 脚本只用参数化 SQL 访问这些表；表名/列名是插件自己的约定，与其它插件无关。
--
-- 工作空间隔离：计划属于某个项目（project_id）与某个工作空间工作类型（work_type）。

create table if not exists test_plan (
    id              bigint       not null auto_increment,
    project_id      bigint       not null,
    work_type       varchar(32)  not null,
    name            varchar(200) not null,
    description     varchar(2000),
    environment     varchar(64),
    case_ids        varchar(1024),
    status          varchar(32)  not null default 'DRAFT',
    schedule_type   varchar(16)  not null default 'MANUAL',
    cron_expression varchar(128),
    creator         varchar(64),
    create_time     datetime(6),
    update_time     datetime(6),
    is_deleted      tinyint      not null default 0,
    primary key (id),
    key idx_test_plan_scope (project_id, work_type),
    key idx_test_plan_status (status)
) engine = InnoDB;

create table if not exists plan_execution (
    id           bigint      not null auto_increment,
    project_id   bigint      not null,
    work_type    varchar(32) not null,
    plan_id      bigint      not null,
    trigger_type varchar(32),
    status       varchar(32),
    start_time   datetime(6),
    end_time     datetime(6),
    operator     varchar(64),
    create_time  datetime(6),
    primary key (id),
    key idx_plan_execution_plan (plan_id)
) engine = InnoDB;

-- 计划排期（甘特图/WBS）：起止日期。**扩展表**——不改 test_plan 主表
create table if not exists plan_schedule (
    plan_id    bigint      not null,
    start_date varchar(16),
    end_date   varchar(16),
    primary key (plan_id)
) engine = InnoDB;

-- 计划**实际**排期与人工（甘特图对照计划 vs 实际）：**扩展表**——不改 test_plan
create table if not exists plan_actual (
    plan_id      bigint      not null,
    actual_start varchar(16),
    actual_end   varchar(16),
    effort       double,
    primary key (plan_id)
) engine = InnoDB;

-- 计划的**迭代归属**（需求 29-7）：一个计划可归入某项目迭代，便于「按迭代看」。扩展表（守建表只建不改）。
create table if not exists plan_iteration (
    plan_id      bigint      not null,
    iteration_id bigint      not null,
    update_time  datetime(6),
    primary key (plan_id)
) engine = InnoDB;

-- 计划的**外部事件触发**（H-11）：一个计划一个 hook token——代码提交 / MR 合并等事件 POST 到
-- `/api/v1/hooks/plans/{token}` 即触发该计划执行（**匿名**，token 即凭据）。扩展表（守建表只建不改）。
create table if not exists plan_hook (
    plan_id       bigint      not null,
    token         varchar(64) not null,
    enabled       tinyint     not null default 1,
    branch_filter varchar(255),
    update_time   datetime(6),
    primary key (plan_id),
    unique key uk_plan_hook_token (token)
) engine = InnoDB;

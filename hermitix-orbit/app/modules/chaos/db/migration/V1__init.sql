-- 混沌演练（S-147 P1）：演练场景 / 场景目标 / 故障模板库（MySQL 方言）。
-- 建表只建不改；两方言只差类型声明，语义与索引完全一致。

create table if not exists chaos_scenario (
    id          bigint       not null auto_increment,
    project_id  bigint       not null,
    work_type   varchar(32)  not null,
    name        varchar(200) not null,
    description varchar(512),
    -- 故障类型：取自 chaos_fault_template.fault_type（CPU/内存/进程/网络/磁盘/主机等）
    fault_type   varchar(64)  not null,
    -- 目标类型：HOST/INSTANCE/SERVICE/NAMESPACE（P1 只到 HOST/INSTANCE）
    target_type  varchar(32)  not null,
    -- 目标 id 列表（JSON 数组，P1 以 HOST/INSTANCE id 为主）
    target_ids   text,
    -- 注入参数（JSON，按故障类型，P1 只校验合法性，不真注入）
    inject_params text,
    -- 稳态假设（JSON 断言集：HTTP 拨测 / 指标阈值 / 日志无错；必填，无稳态不给执行）
    steady_state  text,
    -- 爆炸半径：最多影响几台/备份实例（≥1）
    blast_radius  int          not null default 1,
    enabled       tinyint      not null default 1,
    creator       varchar(64),
    create_time   datetime(6),
    update_time   datetime(6),
    is_deleted    tinyint      not null default 0,
    primary key (id),
    key idx_chaos_scenario_scope (project_id, work_type),
    -- 场景名**项目 × 工作类型内唯一**（S-173）：含 is_deleted 让软删行不占键，软删时另改写 name 释放键。
    unique key uk_chaos_scenario_name (project_id, work_type, name, is_deleted)
) engine = InnoDB;

create table if not exists chaos_scenario_target (
    id           bigint      not null auto_increment,
    scenario_id  bigint      not null,
    target_type  varchar(32) not null,
    target_id    bigint      not null,
    target_name  varchar(200),
    create_time  datetime(6),
    update_time  datetime(6),
    is_deleted   tinyint     not null default 0,
    primary key (id),
    key idx_chaos_target_scenario (scenario_id, is_deleted)
) engine = InnoDB;

-- 故障模板库：故障类型 -> 注入参数 schema + 默认稳态假设；数据化，内置 ChaosBlade 常见项，可追加。
create table if not exists chaos_fault_template (
    id                 bigint       not null auto_increment,
    fault_type         varchar(64)  not null,
    fault_name         varchar(200) not null,
    param_schema       text,                       -- JSON schema：注入参数的字段与校验规则
    default_steady_state text,                      -- JSON：默认稳态假设断言集
    description        varchar(512),
    enabled            tinyint      not null default 1,
    creator            varchar(64),
    create_time        datetime(6),
    update_time        datetime(6),
    is_deleted         tinyint      not null default 0,
    primary key (id),
    unique key uk_chaos_fault_template_type (fault_type, is_deleted)
) engine = InnoDB;

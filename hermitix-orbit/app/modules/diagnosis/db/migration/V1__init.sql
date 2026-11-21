-- 问题分析插件（MySQL 方言）。
-- 一个「分析案」= 一次故障 / 性能问题的排查工作区（项目级）：把线索汇总到一起，按规则给建议 / 排查方向。

create table if not exists diag_case (
    id          bigint       not null auto_increment,
    project_id  bigint       not null,
    work_type   varchar(32)  not null,
    title       varchar(255) not null,
    -- 现象 / 症状描述
    symptom     longtext,
    -- OPEN（待分析）/ ANALYZING（分析中）/ RESOLVED（已解决）
    status      varchar(16)  not null default 'OPEN',
    tags        varchar(512),
    creator     varchar(64),
    create_time datetime(6),
    update_time datetime(6),
    is_deleted  tinyint      not null default 0,
    primary key (id),
    key idx_diag_case_scope (project_id, work_type, is_deleted)
) engine = InnoDB;

-- 线索：汇总到一起的排查材料（文本 / 指标 / 日志 / AWR / 火焰图…）
create table if not exists diag_clue (
    id          bigint       not null auto_increment,
    case_id     bigint       not null,
    kind        varchar(16)  not null default 'TEXT',
    title       varchar(255),
    content     longtext,
    create_time datetime(6),
    primary key (id),
    key idx_diag_clue_case (case_id, id)
) engine = InnoDB;

-- 规则库（**平台级**）：命中关键词 → 给出建议 / 排查方向。首读自动种入内置规则（见 DiagRuleList）。
create table if not exists diag_rule (
    id          bigint        not null auto_increment,
    -- ALL / DB / JVM / NETWORK / APP
    scope       varchar(16)   not null default 'ALL',
    name        varchar(255)  not null,
    -- 触发关键词：逗号分隔；**任一命中**即触发
    keywords    varchar(1000) not null,
    -- 建议 / 排查方向（Markdown）
    advice      longtext,
    order_index int           not null default 0,
    enabled     tinyint       not null default 1,
    is_deleted  tinyint       not null default 0,
    primary key (id)
) engine = InnoDB;

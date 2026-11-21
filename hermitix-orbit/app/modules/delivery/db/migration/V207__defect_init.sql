-- 缺陷管理插件（MySQL 方言）。
-- 脚本只用参数化 SQL 访问这些表；表名/列名是插件自己的约定，与其它插件无关。
--
-- 工作空间隔离：缺陷属于某个项目（project_id）与某个工作空间工作类型（work_type）。

create table if not exists defect (
    id          bigint       not null auto_increment,
    project_id  bigint       not null,
    work_type   varchar(32)  not null,
    title       varchar(200) not null,
    description varchar(2000),
    module      varchar(128),
    severity    varchar(16),
    priority    varchar(16),
    status      varchar(32)  not null default 'NEW',
    assignee    varchar(64),
    reporter    varchar(64),
    environment varchar(64),
    version     varchar(64),
    -- 分类 / 处理人（成员 id）/ 解决方案——原 defect_ext 扩展表，重构期并入主表
    category    varchar(32),
    assignee_id bigint,
    resolution  text,
    -- 结构性字段——原 defect_field_ext 扩展表，重构期并入主表
    source       varchar(32),
    repro_chance varchar(32),
    steps        longtext,
    expected     longtext,
    actual       longtext,
    fix_version  varchar(64),
    due_date     varchar(16),
    tags         varchar(512),
    -- 归属迭代（sys_project_iteration.id）——原 defect_iteration 扩展表，重构期并入主表
    iteration_id bigint,
    create_time datetime(6),
    update_time datetime(6),
    is_deleted  tinyint      not null default 0,
    primary key (id),
    key idx_defect_scope (project_id, work_type),
    key idx_defect_status (status),
    key idx_defect_module (module)
) engine = InnoDB;

create table if not exists defect_transition (
    id          bigint      not null auto_increment,
    defect_id   bigint      not null,
    from_status varchar(32),
    to_status   varchar(32),
    comment     varchar(1000),
    operator    varchar(64),
    create_time datetime(6),
    primary key (id),
    key idx_defect_transition_defect (defect_id)
) engine = InnoDB;

-- 缺陷关联对象（测试记录 / 测试用例）
create table if not exists defect_link (
    id        bigint      not null auto_increment,
    defect_id bigint      not null,
    ref_type  varchar(32) not null,
    ref_id    bigint      not null,
    primary key (id),
    unique key uk_defect_link (defect_id, ref_type, ref_id)
) engine = InnoDB;

-- 缺陷类型字典（需求 6）：按**工作类型**分组——不同工作类型各有自己的缺陷类型。
-- **平台级**字典（不按项目隔离），由「缺陷类型管理」页维护；某工作类型首次读取时自动种入
-- 默认类型（见 DefectCategoryHandler）。重复校验放在脚本里；唯一键含 is_deleted，软删行不占键（S-173）。
create table if not exists defect_category (
    id          bigint      not null auto_increment,
    work_type   varchar(32) not null,
    name        varchar(64) not null,
    color       varchar(16),
    order_index int         not null default 0,
    enabled     tinyint     not null default 1,
    create_time datetime(6),
    update_time datetime(6),
    is_deleted  tinyint     not null default 0,
    primary key (id),
    key idx_defect_category_type (work_type),
    -- 缺陷类型名**工作类型内唯一**（S-173）：含 is_deleted；软删时另改写 name 释放键。
    unique key uk_defect_category_name (work_type, name, is_deleted)
) engine = InnoDB;

-- 外部缺陷系统连接配置（**平台级单行** id=1）：同 sqlite 表注释。token 是密钥（读取掩码、留空保留）。
create table if not exists defect_external_config (
    id          bigint      not null,
    `system`    varchar(16) not null default 'GITHUB',
    api_base    varchar(255),
    repo        varchar(255),
    token       varchar(512),
    enabled     tinyint     not null default 0,
    update_time datetime(6),
    primary key (id)
) engine = InnoDB;

-- 缺陷 ↔ 外部工单链接（1:1）。
create table if not exists defect_external (
    defect_id    bigint       not null,
    `system`     varchar(16)  not null default 'GITHUB',
    external_key varchar(64),
    external_url varchar(512),
    state        varchar(32),
    update_time  datetime(6),
    primary key (defect_id)
) engine = InnoDB;

create table if not exists defect_attachment (
    id           bigint       not null auto_increment,
    defect_id    bigint       not null,
    token        varchar(64)  not null,
    filename     varchar(255),
    content_type varchar(128),
    size         bigint       not null default 0,
    uploader     varchar(64),
    create_time  datetime(6),
    primary key (id),
    key idx_defect_attachment (defect_id)
) engine = InnoDB;

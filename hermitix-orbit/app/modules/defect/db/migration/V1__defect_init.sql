-- M11 缺陷域运行期表（MySQL 方言）。字段与 delivery 历史 V207 保持一致。
-- 主键暂沿用 bigint auto_increment；乙类 #11 的 ULID 裁面尚未裁定。

create table if not exists m11_defect (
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
    category    varchar(32),
    assignee_id bigint,
    resolution  text,
    source       varchar(32),
    repro_chance varchar(32),
    steps        longtext,
    expected     longtext,
    actual       longtext,
    fix_version  varchar(64),
    due_date     varchar(16),
    tags         varchar(512),
    iteration_id bigint,
    create_time datetime(6),
    update_time datetime(6),
    is_deleted  tinyint      not null default 0,
    primary key (id),
    key idx_m11_defect_scope (project_id, work_type),
    key idx_m11_defect_status (status),
    key idx_m11_defect_module (module)
) engine = InnoDB;

create table if not exists m11_defect_transition (
    id          bigint      not null auto_increment,
    defect_id   bigint      not null,
    from_status varchar(32),
    to_status   varchar(32),
    comment     varchar(1000),
    operator    varchar(64),
    create_time datetime(6),
    primary key (id),
    key idx_m11_defect_transition_defect (defect_id)
) engine = InnoDB;

create table if not exists m11_defect_link (
    id        bigint      not null auto_increment,
    defect_id bigint      not null,
    ref_type  varchar(32) not null,
    ref_id    bigint      not null,
    primary key (id),
    unique key uk_m11_defect_link (defect_id, ref_type, ref_id)
) engine = InnoDB;

create table if not exists m11_defect_category (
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
    key idx_m11_defect_category_type (work_type),
    unique key uk_m11_defect_category_name (work_type, name, is_deleted)
) engine = InnoDB;

create table if not exists m11_defect_external_config (
    id          bigint      not null,
    `system`    varchar(16) not null default 'GITHUB',
    api_base    varchar(255),
    repo        varchar(255),
    token       varchar(512),
    enabled     tinyint     not null default 0,
    update_time datetime(6),
    primary key (id)
) engine = InnoDB;

create table if not exists m11_defect_external (
    defect_id    bigint       not null,
    `system`     varchar(16)  not null default 'GITHUB',
    external_key varchar(64),
    external_url varchar(512),
    state        varchar(32),
    update_time  datetime(6),
    primary key (defect_id)
) engine = InnoDB;

create table if not exists m11_defect_attachment (
    id           bigint       not null auto_increment,
    defect_id    bigint       not null,
    token        varchar(64)  not null,
    filename     varchar(255),
    content_type varchar(128),
    size         bigint       not null default 0,
    uploader     varchar(64),
    create_time  datetime(6),
    primary key (id),
    key idx_m11_defect_attachment (defect_id)
) engine = InnoDB;

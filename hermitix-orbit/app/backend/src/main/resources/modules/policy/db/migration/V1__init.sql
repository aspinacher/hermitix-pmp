-- 测试流程规范插件（MySQL 方言）。
create table if not exists pm_policy_profile (
    id          bigint      not null auto_increment,
    scope       varchar(32) not null,
    project_id  bigint,
    work_type   varchar(32),
    name        varchar(128) not null,
    enabled     tinyint     not null default 1,
    create_time datetime(6),
    update_time datetime(6),
    primary key (id),
    key idx_pm_policy_profile_scope (scope, project_id, work_type)
) engine = InnoDB;

create table if not exists pm_policy_rule (
    id          bigint      not null auto_increment,
    profile_id  bigint      not null,
    code        varchar(128) not null,
    type        varchar(32) not null,
    target      varchar(128) not null,
    predicate   varchar(128) not null,
    params      text,
    strictness  varchar(16) not null,
    message     varchar(512),
    doc_url     varchar(512),
    enabled     tinyint     not null default 1,
    create_time datetime(6),
    update_time datetime(6),
    primary key (id),
    key idx_pm_policy_rule_profile (profile_id, enabled)
) engine = InnoDB;

create table if not exists pm_policy_violation (
    id          bigint      not null auto_increment,
    rule_code   varchar(128) not null,
    subject     varchar(64),
    subject_id  varchar(64),
    action      varchar(64),
    outcome     varchar(32) not null,
    user_id     varchar(128),
    project_id  bigint,
    work_type   varchar(32),
    detail      text,
    create_time datetime(6),
    primary key (id),
    key idx_pm_policy_violation_create (create_time),
    key idx_pm_policy_violation_subject (subject, subject_id)
) engine = InnoDB;

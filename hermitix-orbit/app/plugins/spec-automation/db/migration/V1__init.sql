-- 自动化脚本（MySQL 方言）。按工作类型拆分的「用例/场景」模块；数据按工作空间隔离（project_id + work_type）。

create table if not exists auto_script (
    id          bigint       not null auto_increment,
    project_id  bigint       not null,
    work_type   varchar(32)  not null,
    name        varchar(200) not null,
    description varchar(2000),
    module      varchar(128),
    tags        varchar(512),
    framework    varchar(200),
    repo_path    varchar(200),
    entry        varchar(200),
    creator     varchar(64),
    create_time datetime(6),
    update_time datetime(6),
    is_deleted  tinyint      not null default 0,
    primary key (id),
    key idx_auto_script_scope (project_id, work_type)
) engine = InnoDB;

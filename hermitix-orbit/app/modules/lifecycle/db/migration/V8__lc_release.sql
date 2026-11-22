-- LC-07 发布计划与上线检查单：发布计划（版本/窗口/回滚预案）+ 上线检查单逐项勾选留痕（设计册 04 §四）
-- 发布四态 PLANNED|EXECUTING|SUCCESS|ROLLED_BACK；检查项三组 PRE|DURING|POST，result 0=未勾 1=✅ 2=❎。
-- 注意：检查项分组列名用 grp（group 是 MySQL 保留字）。
create table if not exists lc_release (
    id bigint auto_increment primary key,
    project_id bigint not null,
    version varchar(64) not null,
    window_start varchar(16),
    window_end varchar(16),
    scope_text varchar(1000),
    rollback_plan varchar(1000),
    status varchar(16) not null default 'PLANNED',
    executor varchar(100),
    create_time datetime,
    key idx_lc_release_project (project_id)
);

create table if not exists lc_release_check (
    id bigint auto_increment primary key,
    release_id bigint not null,
    grp varchar(16) not null,
    item_text varchar(500) not null,
    sort int not null default 0,
    done_by varchar(100),
    done_at datetime,
    result int not null default 0,
    note varchar(500),
    key idx_lc_release_check_release (release_id)
);

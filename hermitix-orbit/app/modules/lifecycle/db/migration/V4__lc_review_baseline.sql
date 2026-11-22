-- LC-04 设计评审与基线：评审记录（一条一纪要）+ 意见清单 + 基线标记（设计册 08 §四）
create table if not exists lc_review (
    id bigint auto_increment primary key,
    project_id bigint not null,
    target_type varchar(16) not null,
    target_ref varchar(200) not null,
    conclusion varchar(20) not null,
    participants varchar(500),
    review_date varchar(16),
    creator varchar(100),
    create_time datetime,
    key idx_lc_review_project (project_id)
);

create table if not exists lc_review_opinion (
    id bigint auto_increment primary key,
    review_id bigint not null,
    opinion_text varchar(1000) not null,
    sort int not null default 0,
    key idx_lc_opinion_review (review_id)
);

create table if not exists lc_baseline (
    id bigint auto_increment primary key,
    project_id bigint not null,
    target_type varchar(16) not null,
    target_ref varchar(200) not null,
    baseline_tag varchar(64) not null,
    snapshot_ref varchar(200),
    set_by varchar(100),
    set_at datetime,
    unique key uk_lc_baseline (project_id, target_type, target_ref, baseline_tag)
);

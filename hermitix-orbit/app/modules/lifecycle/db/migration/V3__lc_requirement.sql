-- LC-03 需求登记/评审/RTM：需求条目 + 评审记录 + 追溯链（设计册 03 §四 + 实施修正）
-- 实施修正：RTM 追溯链用本域自持 link 表——test_case/defect 为跨域表，不加字段（插件隔离）；
-- 评审按设计册一条一记录（append-only 时间线）。
create table if not exists lc_requirement (
    id bigint auto_increment primary key,
    project_id bigint not null,
    code varchar(32) not null,
    title varchar(200) not null,
    description text,
    priority varchar(4) not null default 'P2',
    status varchar(20) not null default 'DRAFT',
    charter_milestone_id bigint,
    creator varchar(100),
    create_time datetime,
    modify_time datetime,
    unique key uk_lc_requirement_code (project_id, code),
    key idx_lc_requirement_project (project_id)
);

create table if not exists lc_requirement_review (
    id bigint auto_increment primary key,
    requirement_id bigint not null,
    conclusion varchar(20) not null,
    participants varchar(500),
    review_date varchar(16),
    note varchar(1000),
    create_time datetime,
    key idx_lc_review_req (requirement_id)
);

create table if not exists lc_requirement_link (
    id bigint auto_increment primary key,
    requirement_id bigint not null,
    target_type varchar(16) not null,
    target_id bigint not null,
    create_time datetime,
    unique key uk_lc_link (requirement_id, target_type, target_id)
);

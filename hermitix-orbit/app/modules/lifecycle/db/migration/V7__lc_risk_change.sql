-- LC-06 风险与变更登记：风险登记册 + 变更申请（设计册 07 §四）
-- 风险三态 OPEN|TRACKING|CLOSED；变更提→评→批/拒，结论一旦非 PENDING 不可再改
-- （数据层保护见 sql/lc-risk.sql change.update 的 and conclusion = 'PENDING'）。
create table if not exists lc_risk (
    id bigint auto_increment primary key,
    project_id bigint not null,
    description varchar(1000) not null,
    level varchar(8) not null default 'MID',
    status varchar(16) not null default 'OPEN',
    mitigation varchar(1000),
    close_note varchar(1000),
    creator varchar(100),
    create_time datetime,
    modify_time datetime,
    key idx_lc_risk_project (project_id)
);

create table if not exists lc_change (
    id bigint auto_increment primary key,
    project_id bigint not null,
    code varchar(32) not null,
    content varchar(2000) not null,
    impact_text varchar(1000),
    conclusion varchar(16) not null default 'PENDING',
    reviewer varchar(100),
    ref_requirement_id bigint,
    create_time datetime,
    unique key uk_lc_change_code (project_id, code),
    key idx_lc_change_project (project_id)
);

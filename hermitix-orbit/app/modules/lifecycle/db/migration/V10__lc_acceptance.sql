-- LC-09 验收单流程：验收单（标题/依据/客户签字位/结论）+ 验收项清单逐项确认（设计册 10 §四）
-- 验收单结论 PENDING|PASSED|CONDITIONAL|FAILED：出生一律 PENDING，流转只走 PUT（与 charter/release 同口径）；
-- 验收项 result PENDING|PASS|CONDITIONAL|FAIL；❌ 项「转缺陷」本阶段只落 defect_ref（defect 域软依赖，
-- 登记本身由 LC-06 缺陷域承载，不做跨域调用）。
create table if not exists lc_acceptance (
    id bigint auto_increment primary key,
    project_id bigint not null,
    title varchar(200) not null,
    basis_ref varchar(100),
    accept_date varchar(16),
    customer_signer varchar(100),
    customer_sign_at varchar(16),
    conclusion varchar(16) not null default 'PENDING',
    creator varchar(100),
    create_time datetime,
    key idx_lc_acceptance_project (project_id)
);

create table if not exists lc_acceptance_item (
    id bigint auto_increment primary key,
    acceptance_id bigint not null,
    deliverable varchar(500) not null,
    result varchar(16) not null default 'PENDING',
    note varchar(500),
    defect_ref varchar(64),
    key idx_lc_acceptance_item_acceptance (acceptance_id)
);

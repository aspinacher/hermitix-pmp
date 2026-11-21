-- lifecycle 域初始化（S-312 LC-01 立项单与合同里程碑）
create table if not exists lc_charter (
    id bigint auto_increment primary key,
    project_id bigint not null,
    title varchar(200) not null,
    customer varchar(200),
    contract_no varchar(100),
    start_date date,
    end_date date,
    goal_text text,
    status varchar(20) not null default 'DRAFT',
    creator varchar(100),
    create_time datetime,
    modify_time datetime,
    key idx_lc_charter_project (project_id)
);

create table if not exists lc_milestone (
    id bigint auto_increment primary key,
    charter_id bigint not null,
    name varchar(200) not null,
    due_date date,
    status varchar(20) not null default 'PENDING',
    sort int not null default 0,
    note varchar(500),
    key idx_lc_milestone_charter (charter_id)
);

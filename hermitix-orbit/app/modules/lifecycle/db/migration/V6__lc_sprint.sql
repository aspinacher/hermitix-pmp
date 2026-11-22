-- LC-05 工时与迭代跟踪：迭代（Sprint）与工时登记（设计册 06 §四）
create table if not exists lc_sprint (
    id bigint auto_increment primary key,
    project_id bigint not null,
    name varchar(100) not null,
    start_date varchar(16),
    end_date varchar(16),
    goal_text varchar(500),
    status varchar(16) not null default 'PLANNED',
    create_time datetime,
    modify_time datetime,
    key idx_lc_sprint_project (project_id)
);

create table if not exists lc_timesheet (
    id bigint auto_increment primary key,
    sprint_id bigint not null,
    member varchar(100) not null,
    work_date varchar(16),
    hours decimal(5,1) not null,
    note varchar(500),
    card_ref varchar(64),
    create_time datetime,
    key idx_lc_timesheet_sprint (sprint_id)
);

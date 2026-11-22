-- LC-08 运维值班与事件：值班排班 + 事件登记与节点流转（设计册 09 §四）
-- 事件状态机 FOUND|RESPONDING|RESOLVED|REVIEWED：时间线各节点以内联时间戳列留痕
-- （设计册的「时间线内联 JSON」简化为 found_at / responded_at / resolved_at 三列）；
-- 流转的数据层守卫见 sql/lc-duty-event.sql 的 event.mark* 三条专用键（where 带前态）。
create table if not exists lc_duty (
    id bigint auto_increment primary key,
    project_id bigint not null,
    member varchar(100) not null,
    contact varchar(200),
    start_date varchar(16),
    end_date varchar(16),
    create_time datetime,
    key idx_lc_duty_project (project_id)
);

create table if not exists lc_event (
    id bigint auto_increment primary key,
    project_id bigint not null,
    code varchar(32) not null,
    title varchar(200) not null,
    level varchar(4) not null default 'P3',
    status varchar(16) not null default 'FOUND',
    found_at datetime,
    responded_at datetime,
    resolved_at datetime,
    duty_member varchar(100),
    root_cause varchar(1000),
    alert_ref varchar(64),
    creator varchar(100),
    create_time datetime,
    unique key uk_lc_event_code (project_id, code),
    key idx_lc_event_project (project_id)
);

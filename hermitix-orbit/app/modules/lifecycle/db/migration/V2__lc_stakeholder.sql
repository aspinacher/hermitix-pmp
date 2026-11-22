-- LC-02 干系人登记：charter 内嵌的干系人表（设计册 05 §四）
create table if not exists lc_stakeholder (
    id bigint auto_increment primary key,
    charter_id bigint not null,
    name varchar(100) not null,
    role varchar(20) not null,
    org varchar(200),
    contact varchar(200),
    concern varchar(500),
    influence varchar(10) not null default 'MID',
    create_time datetime,
    key idx_lc_stakeholder_charter (charter_id)
);

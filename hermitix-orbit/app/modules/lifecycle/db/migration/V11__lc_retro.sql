-- LC-10 复盘报告：复盘记录 + 三栏结论条目（做得好/待改进/行动项）+ 素材挂接（设计册 11 §四）
-- 条目三类 GOOD|IMPROVE|ACTION：行动项带责任人与期限，status 流转 OPEN|DONE。
-- held_date/due_date 是 varchar(16) 日期列（口径同 LC-05/08，超长输入由 handler 截断）。
-- data_snapshot 是登记时点的聚合快照（defect 总数/事件数/风险关闭率/工时合计）JSON 文本列——
-- 复盘是时点结论，不随后续数据变更刷新（设计册 §六）。
create table if not exists lc_retro (
    id bigint auto_increment primary key,
    project_id bigint not null,
    title varchar(200) not null,
    held_date varchar(16),
    data_snapshot text,
    creator varchar(100),
    create_time datetime,
    key idx_lc_retro_project (project_id)
);

create table if not exists lc_retro_item (
    id bigint auto_increment primary key,
    retro_id bigint not null,
    kind varchar(16) not null,
    text varchar(1000) not null,
    owner varchar(100),
    due_date varchar(16),
    status varchar(16) not null default 'OPEN',
    key idx_lc_retro_item_retro (retro_id)
);

create table if not exists lc_retro_ref (
    id bigint auto_increment primary key,
    retro_id bigint not null,
    ref_type varchar(16) not null,
    ref_id bigint not null,
    unique key uk_lc_retro_ref (retro_id, ref_type, ref_id),
    key idx_lc_retro_ref_retro (retro_id)
);

-- 测试数据集（S-220 MVP，16 册 §一）：数据行在 FileStore，库里只有登记与元信息。
create table if not exists dataset (
    id           bigint       not null auto_increment,
    project_id   bigint       not null,
    work_type    varchar(32)  not null,
    name         varchar(128) not null,
    description  varchar(512),
    columns_json text,
    row_count    int          not null default 0,
    file_key     varchar(255),
    index_json   text,
    source       varchar(16)  not null default 'IMPORT',
    sanitize_applied tinyint  not null default 0,
    take_strategy varchar(16) not null default 'SEQUENTIAL',
    version      int          not null default 1,
    state_rev    bigint       not null default 0,
    create_time  varchar(32),
    update_time  varchar(32),
    is_deleted   tinyint      not null default 0,
    primary key (id),
    unique key uk_dataset_name (project_id, work_type, name, is_deleted)
) engine = InnoDB;
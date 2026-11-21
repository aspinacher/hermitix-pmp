-- 便签插件（MySQL 方言）：个人便签，只有本人能读写自己的
create table if not exists note (
    id          bigint       not null auto_increment,
    user_id     bigint       not null,
    content     text         not null,
    color       varchar(16)  not null default 'yellow',
    create_time varchar(32)  not null,
    update_time varchar(32)  not null,
    primary key (id),
    key idx_note_user (user_id)
) engine = InnoDB;

-- 个人便签的画布坐标与大小（便签墙式画布；与主表分开的扩展表）
create table if not exists note_pos (
    note_id bigint not null,
    x       double,
    y       double,
    w       double,
    h       double,
    primary key (note_id)
) engine = InnoDB;

-- 个人便签的**分组标签**（H-2）：note_id → 自由文本标签（扩展表）。有行 = 已分组；改回未分组即删行。
create table if not exists note_tag (
    note_id     bigint      not null,
    tag         varchar(64) not null default '',
    update_time varchar(32),
    primary key (note_id)
) engine = InnoDB;

-- 个人便签墙（画布）：个人作用域下也可以有**多个**便签墙；便签归属哪个画布走扩展表（守「建表只建不改」）。
-- 老便签（没有归属记录的）由界面按「未归属即默认画布」处理（查询用 left join，无需回填补数据）。
create table if not exists note_canvas (
    id          bigint       not null auto_increment,
    user_id     bigint       not null,
    name        varchar(128) not null,
    order_index int          not null default 0,
    create_time datetime(6),
    update_time datetime(6),
    is_deleted  tinyint      not null default 0,
    primary key (id),
    unique key uk_note_canvas_name (user_id, name, is_deleted)
) engine = InnoDB;

-- 便签 → 个人画布的归属（note_id 主键，1:1）
create table if not exists note_note_canvas (
    note_id   bigint not null,
    canvas_id bigint not null,
    primary key (note_id)
) engine = InnoDB;

-- 便签软删（「直接删 + 撤销条」交互的前提）：note 主表不能改（建表只建不改），
-- 用扩展表记删除态（note_id 主键，有行 = 删除态；恢复即删行）。
create table if not exists note_deleted (
    note_id    bigint not null,
    deleted_at datetime(6),
    primary key (note_id)
) engine = InnoDB;

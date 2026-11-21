-- 知识库插件（MySQL 方言）。
-- 经验分享 / 踩坑记录 / 最佳实践 / 总结复盘 / FAQ：项目级（project_id + work_type），正文为 Markdown。

create table if not exists knowledge_entry (
    id          bigint       not null auto_increment,
    project_id  bigint       not null,
    work_type   varchar(32)  not null,
    -- EXPERIENCE（经验分享）/ PITFALL（踩坑记录）/ BEST_PRACTICE（最佳实践）/ SUMMARY（总结复盘）/ FAQ
    kind        varchar(16)  not null default 'EXPERIENCE',
    title       varchar(255) not null,
    content     longtext,
    -- 标签：逗号分隔
    tags        varchar(512),
    author      varchar(64),
    pinned      tinyint      not null default 0,
    views       int          not null default 0,
    likes       int          not null default 0,
    create_time datetime(6),
    update_time datetime(6),
    is_deleted  tinyint      not null default 0,
    primary key (id),
    key idx_knowledge_scope (project_id, work_type, kind, is_deleted)
) engine = InnoDB;

-- 点赞：一个用户对一条内容最多一赞（唯一键）。likes 计数冗余在主表，点赞 / 取消随之加减。
create table if not exists knowledge_like (
    entry_id    bigint      not null,
    username    varchar(64) not null,
    create_time datetime(6),
    primary key (entry_id, username)
) engine = InnoDB;

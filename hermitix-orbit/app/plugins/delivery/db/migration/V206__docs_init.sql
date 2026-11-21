-- 项目文档插件（MySQL 方言）：**文档树**（每一级都是文档，思源式）+ 三种查看方式（个人 / 当前工作类型 / 当前项目）。
-- 正文存库（`doc_document.content`）；文档按**工作空间**（项目 × 工作类型）隔离：主表只按 project_id 归属，
-- 工作类型放**扩展表** doc_scope（遵循「建表只建不改」——不给 doc_document 加列，老库也能平滑升级）。
-- 「分类」`category` 与早期的 `doc_folder` **已弃用**（表留着不删，老数据不掉）：树改由 doc_node 表达。

create table if not exists doc_document (
    id          bigint       not null auto_increment,
    project_id  bigint       not null,
    -- 已弃用（改用文档树 + 标签）
    category    varchar(32),
    title       varchar(255) not null,
    content     longtext,
    creator     varchar(64),
    create_time varchar(32),
    update_time varchar(32),
    is_deleted  tinyint      not null default 0,
    primary key (id),
    key idx_doc_scope (project_id, category)
) engine = InnoDB;

-- 文档的**树位置**：父文档 id（为空即顶层）、同级排序。文档下挂子文档——不再有独立的「文件夹」。
-- 老文档没有本表行 → 视为顶层（不丢内容）。
create table if not exists doc_node (
    document_id   bigint not null,
    parent_doc_id bigint,
    order_index   int    not null default 0,
    primary key (document_id)
) engine = InnoDB;

-- **个人文档**：有本表行即「个人」（owner = user_id），`doc_document.project_id` 存 0。
-- 个人文档**不写 doc_scope**，所以「当前项目」聚合天然看不到别人的个人文档。
create table if not exists doc_personal (
    document_id bigint not null,
    user_id     bigint not null,
    primary key (document_id),
    key idx_doc_personal_owner (user_id)
) engine = InnoDB;

-- 文档的工作空间归属（项目 × 工作类型）：一个文档一行（主表只到「项目」，这里补「工作类型」）
create table if not exists doc_scope (
    document_id bigint      not null,
    work_type   varchar(32) not null,
    primary key (document_id),
    key idx_doc_scope_type (work_type)
) engine = InnoDB;

-- 本表引入前建的文档默认归到「功能测试」，避免升级后从界面消失（`ignore` 幂等：重复执行不报错）。
-- **排除个人文档**（它们只写 doc_personal，不写 doc_scope）——否则每次启动都会把个人文档塞进功能测试。
insert ignore into doc_scope (document_id, work_type)
select d.id, 'functional' from doc_document d
where d.is_deleted = 0
  and not exists (select 1 from doc_personal p where p.document_id = d.id);

-- 【已弃用】文件夹：文档树改由 doc_node 表达（每一级都是文档）；表留着不删，老数据不掉。
create table if not exists doc_folder (
    id          bigint      not null auto_increment,
    project_id  bigint      not null,
    work_type   varchar(32) not null,
    parent_id   bigint,
    name        varchar(255) not null,
    order_index int         not null default 0,
    create_time varchar(32),
    update_time varchar(32),
    is_deleted  tinyint     not null default 0,
    primary key (id),
    key idx_doc_folder_scope (project_id, work_type, parent_id)
) engine = InnoDB;

-- 文档的**类型**（扩展表；主表不动）：kind 缺省 MARKDOWN。`folder_id` 已弃用（改用 doc_node）。
create table if not exists doc_meta (
    document_id bigint      not null,
    kind        varchar(32) not null default 'MARKDOWN',
    folder_id   bigint,
    primary key (document_id)
) engine = InnoDB;

-- 文档分享链接：一个文档一条（删掉即撤销）；token 随机，匿名可读
create table if not exists doc_share (
    token       varchar(64) not null,
    document_id bigint      not null,
    create_time varchar(32),
    primary key (token)
) engine = InnoDB;

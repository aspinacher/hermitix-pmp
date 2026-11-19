-- 制品库插件（MySQL 方言）。语义与 schema-sqlite.sql 完全一致，见那边的注释。
--
-- **插件表而非内核表**（S-166 回退）：制品的判据是「零插件时还做得成吗」——答「做得成」
-- 就不进内核。需要它的域按 `requires: ["artifact"]` 依赖本插件。
--
-- 字节仍只存一份 FileStore（本地 / S3 可切）；本表只记「名字 + 分类 + 存储键 + 令牌」。
create table if not exists artifact (
    id           bigint       not null auto_increment,
    -- 分类：压测引擎 / 挡板 / JDK / 其它——数据化，不写死在代码里
    category     varchar(32)  not null default 'OTHER',
    name         varchar(128) not null,
    version      varchar(64),
    filename     varchar(255) not null,
    store_key    varchar(512) not null,
    size_bytes   bigint       not null default 0,
    mime         varchar(128),
    sha256       varchar(64),
    description  varchar(512),
    uploader     varchar(64),
    -- 匿名下载令牌：目标机上没有平台 JWT，**令牌本身就是授权**（拿得到即下得了）。
    -- 与 sys_upload / docs 公开分享同一范式；非唯一索引（随机 32 hex 无需唯一约束兜底）。
    download_token varchar(64),
    create_time  varchar(32),
    is_deleted   tinyint      not null default 0,
    primary key (id),
    key idx_artifact_category (category),
    key idx_artifact_token (download_token)
) engine = InnoDB;

-- ===== 制品分类目录（S-224）=====
-- **分类从「配置里的一串逗号」变成表**：此前合法分类由 `sys_config` 的 `artifact.categories`
-- 裁定——能**加**（改配置文本）却**不能管**（增删改、排序、说明、图标都没有界面）。
-- 用户要的是「分类需要支持自定义」⇒ 数据化成表并给它一个管理界面。
--
-- **code 与 name 分开**：`code` 是**稳定键**（`artifact.category` 存它、`PerfEngineHandler` 写
-- `ENGINE`、挡板表单比较 `MOCK`），**不该随显示名变化而变**；`name` 是给人看的
-- （此前界面直接显示 `ENGINE` 这种大写代号，不友好）。
--
-- **删除时若有制品在用则拒绝**（在处理器里判）：比外键的「置空 / 级联」更合业务语义——
-- 置空会让制品失去分类、界面上归到哪都不对。
create table if not exists artifact_category (
    id          bigint       not null auto_increment,
    code        varchar(32)  not null,
    name        varchar(64)  not null,
    description varchar(512),
    icon        varchar(64),
    -- **类型约束**：该分类允许的扩展名（逗号分隔；空 = 不限）。
    -- 「压测引擎包」（zip/tar.gz）与「挡板 jar」（jar）的要求本就不同，此前一律放行。
    extensions  varchar(255),
    -- 是否允许下载（1 = 允许）。**只建模不实现**「需签名」——那需要一整套信任链。
    downloadable tinyint     not null default 1,
    -- 1 = 内置分类：可改不可删
    builtin     tinyint      not null default 0,
    sort_order  int          not null default 0,
    create_time varchar(32),
    update_time varchar(32),
    is_deleted  tinyint      not null default 0,
    primary key (id),
    unique key uk_artifact_category_code (code, is_deleted)
) engine = InnoDB;

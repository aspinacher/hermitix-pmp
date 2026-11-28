-- 开放集成插件（M05 开放集成域，MySQL 方言）。
--
-- 建表风格与平台既有模块一致：InnoDB + utf8mb4、时间列 create_time / update_time datetime(6)、
-- 索引 uk_* / idx_* 命名。表名前缀 m05_（目标态一律 mNN_ 两位口径）。
--
-- 主键：ULID char(26)（横切表族与数据规约 §3.1「新表用 ULID」）。
-- **ULID 的两个后果**（本模块内已消化，18 个后续域复制时照此办理即可）：
--   ① 主键由应用侧生成（OpenIds.next()），故插入走 execute(...) 显式写 id 列，
--      不能依赖 ctx.db.insert(...) 返回的自增值（无自增列时它恒为 0）；
--   ② ULID 是 26 位字符串，**不是数字** ⇒ ctx.pathId("id") 用不上（它只认数字），
--      路径 id 由 OpenSupport.pathUlid(...) 取出并校验格式，非法即回 1001。
--
-- 零外键：平台 DDL 一贯零 FK／REFERENCES，关系按 id 在应用层 join（横切规约 §3.2）。
-- 本模块的两处引用都是**弱生命周期绑定**（投递流水由投递器事后写入，不与订阅创建同事务），
-- 故按 §3.2 判据走「仅 idx_ 索引 + 应用层写前校验」。

create table if not exists m05_api_key (
    -- ULID 主键（26 位 Crockford Base32，时间有序 ⇒ 按 id 排序即按创建时间排序）
    id             char(26)      not null,
    -- 客户端密钥名称（全局唯一，人可读、可据此在列表里认出是哪一把）
    name           varchar(128)  not null,
    -- secret 的 SHA-256 十六进制：**只存哈希**，明文仅在签发响应里出现一次，之后不可取回
    key_hash       char(64)      not null,
    -- secret 前缀（回显用；据前缀认密钥，不据前缀还原密钥）
    key_prefix     varchar(16)   not null,
    -- 状态：active（可用）/ deprecated（已轮换出，让位但仍可查）/ revoked（已吊销）
    status         varchar(16)   not null default 'active',
    -- 最近调用时间：本轮 14 个端点不含鉴权入口，由调用方（鉴权链路）回写
    last_call_time datetime(6),
    create_time    datetime(6),
    update_time    datetime(6),
    primary key (id),
    unique key uk_m05_api_key_name (name)
) engine = InnoDB default charset = utf8mb4;

create table if not exists m05_webhook_subscription (
    id             char(26)      not null,
    -- 订阅名称（人可读标签：同一 URL 可有多条订阅（订阅不同事件），没有名字分不清谁是谁）
    -- **不进唯一键**：契约的唯一键是「（事件类型, URL）」，名字只是标签，故允许重名。
    name           varchar(128)  not null,
    -- 订阅目标地址（外发回推地址）
    url            varchar(512)  not null,
    -- 订阅的事件类型码集合：规范化（去重 + 字典序）后逗号分隔
    event_types    varchar(512)  not null,
    -- event_types 的 SHA-256：同一 URL + 同一事件集合不可重复订阅（库层兜底；
    -- 「同一事件类型不得对同一 URL 订阅两次」由应用层逐集合比对，见 open.webhook.listEventTypesByUrl）
    event_key      char(64)      not null,
    -- 签名 secret 的 SHA-256：**只存哈希**，明文仅在创建响应里出现一次
    secret_hash    char(64)      not null,
    -- secret 前缀（回显用）
    secret_prefix  varchar(16)   not null,
    -- 启停：1 = 订阅中；0 = 停用（停用后不再外发，投递器按 enabled 过滤）
    enabled        tinyint       not null default 1,
    create_time    datetime(6),
    update_time    datetime(6),
    primary key (id),
    unique key uk_m05_webhook_subscription_event_url (event_key, url),
    key idx_m05_webhook_subscription_url (url)
) engine = InnoDB default charset = utf8mb4;

create table if not exists m05_webhook_delivery (
    id               char(26)      not null,
    -- 所属订阅（引用 m05_webhook_subscription.id；弱绑定 ⇒ 无 FK，仅 idx_ + 应用层校验）
    subscription_id  char(26)      not null,
    -- 本次投递对应的事件类型码
    event_type       varchar(64)   not null,
    -- 状态：pending（待投）/ success（已送达）/ failed（投递失败）
    status           varchar(16)   not null default 'pending',
    -- 重试次数（首次投递为 0，每重投一次 +1）
    retry_count      int           not null default 0,
    -- 请求摘要（脱敏后的外发请求体摘要，不落完整敏感载荷）
    request_summary  varchar(1000),
    -- 响应摘要（对端回包摘要）
    response_summary varchar(1000),
    -- 对端返回的 HTTP 状态码
    http_status      int,
    -- 本次投递耗时（毫秒）
    duration_ms      int,
    create_time      datetime(6),
    update_time      datetime(6),
    primary key (id),
    key idx_m05_webhook_delivery_status_created (status, create_time),
    key idx_m05_webhook_delivery_subscription (subscription_id)
) engine = InnoDB default charset = utf8mb4;

create table if not exists m05_connector (
    id           char(26)      not null,
    -- 外部系统类型（JIRA 一类）：**唯一键就是本列**（契约「uk_类型」）
    -- 一个外部系统类型只允许一条连接配置——同类型第二条要么改配置，要么换类型。
    type         varchar(32)   not null,
    -- 连接配置名称（展示名；**不进唯一键**，故允许重名）
    name         varchar(128)  not null,
    -- 外部系统端点地址
    endpoint_url varchar(512)  not null,
    -- 连接配置（JSON 字符串；含密钥类字段时按 notification 的口径对敏感键脱敏回显）
    config       text,
    -- 启用状态：1 = 启用；0 = 停用
    enabled      tinyint       not null default 1,
    create_time  datetime(6),
    update_time  datetime(6),
    primary key (id),
    unique key uk_m05_connector_type (type)
) engine = InnoDB default charset = utf8mb4;

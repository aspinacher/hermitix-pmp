-- 通知服务插件（MySQL 方言）。
-- 脚本只用参数化 SQL 访问这些表；表名/列名是插件自己的约定，与其它插件无关。

create table if not exists notification_channel (
    id          bigint       not null auto_increment,
    name        varchar(200) not null,
    -- 渠道类型：EMAIL / WEBHOOK
    type        varchar(32)  not null,
    enabled     tinyint      not null default 1,
    -- 配置以 JSON 字符串存放；对外给对象，敏感键（密钥类）回显为掩码
    config      text,
    -- 作用域（S-78）：GLOBAL＝所有项目都投递；PROJECT＝仅 project_id（work_type 空＝该项目全部类型）
    scope       varchar(16)  not null default 'GLOBAL',
    project_id  bigint,
    work_type   varchar(32),
    create_time datetime(6),
    update_time datetime(6),
    primary key (id),
    -- 渠道名**全局唯一**（S-173）：name 非空、本表无软删，键就是 name 本身。
    unique key uk_notification_channel_name (name)
) engine = InnoDB;

-- 发送记录：渠道的测试消息与后续告警推送都落在这里（不写外键，关联由插件维护）
create table if not exists notification_record (
    id          bigint      not null auto_increment,
    channel_id  bigint      not null,
    -- 发送状态：PENDING / SUCCESS / FAILED
    status      varchar(32),
    message     varchar(2000),
    create_time datetime(6),
    primary key (id),
    key idx_notification_record_channel (channel_id)
) engine = InnoDB;

-- 事件类别规则（S-78）：渠道**订阅哪些事件类别**。零行 = 订阅全部（向后兼容，旧渠道行为不变）；
-- 有行 = 只投递所列类别。**行即订阅**，不设 enabled——停用整个渠道走 notification_channel.enabled。
create table if not exists notification_rule (
    id         bigint      not null auto_increment,
    channel_id bigint      not null,
    -- 事件类别码（一处定义见 NotifyEvents，可经 sys_config: notification.events 外置）
    event_code varchar(64) not null,
    primary key (id),
    unique key uk_notification_rule (channel_id, event_code),
    key idx_notification_rule_channel (channel_id)
) engine = InnoDB;

-- ===== 项目内会话（S-88 P1：发送侧——会话 + @ 指令）=====

create table if not exists msg_channel (
    id          bigint       not null auto_increment,
    project_id  bigint       not null,
    work_type   varchar(32)  not null,
    topic       varchar(200),
    created_by  varchar(100),
    create_time datetime(6),
    is_deleted  tinyint      not null default 0,
    primary key (id),
    key idx_msg_channel_scope (project_id, work_type)
) engine = InnoDB;

create table if not exists msg_entry (
    id            bigint       not null auto_increment,
    channel_id    bigint       not null,
    author_id     bigint       not null,
    body          text         not null,
    mentions_json text,
    create_time   datetime(6),
    primary key (id),
    key idx_msg_entry_channel (channel_id)
) engine = InnoDB;

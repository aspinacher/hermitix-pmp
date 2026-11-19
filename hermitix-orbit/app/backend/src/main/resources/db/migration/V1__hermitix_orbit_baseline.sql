-- 内核表基线（Flyway V1，schema=hermitix_orbit 由 DB_URL 指定）。
-- 来源：原 db/schema-mysql.sql 冻结（41 册 §3.2-2：等价翻译自 sqlite 版，AUTOINCREMENT→AUTO_INCREMENT 等）；
-- 插件表见各插件包内的 db/schema-*.sql（插件侧迁移机制不在本基线内，见 41 册 §3.2-4）。
-- 角色 / 权限点的完整模型由 rbac 插件提供。

create table if not exists sys_user (
    id          bigint       not null auto_increment,
    username    varchar(64)  not null,
    password    varchar(100) not null,
    nickname    varchar(64),
    email       varchar(128),
    phone       varchar(32),
    department  varchar(64),
    -- 头像/Logo 是 data URL，可能较长（前端限 200KB）
    avatar      mediumtext,
    enabled     tinyint      not null default 1,
    -- 最后一次改密时刻（epoch 毫秒）：签发时间更早的令牌一律作废，省掉令牌黑名单
    token_epoch bigint       not null default 0,
    create_time datetime(6),
    update_time datetime(6),
    primary key (id),
    unique key uk_sys_user_username (username)
) engine = InnoDB;

-- 登录失败计数与锁定（H-5）：同一用户名连续失败到阈值即锁定一段时间（防暴力破解）。
create table if not exists sys_login_attempt (
    username     varchar(128) not null,
    fail_count   int          not null default 0,
    locked_until datetime(6),
    update_time  datetime(6),
    primary key (username)
) engine = InnoDB;

-- 二步验证（H-5，TOTP）：一个用户一行；secret 为 Base32（认证器 App 用）。enabled=0 表示已生成未启用。
create table if not exists sys_user_totp (
    user_id     bigint       not null,
    secret      varchar(64)  not null,
    enabled     tinyint      not null default 0,
    create_time datetime(6),
    update_time datetime(6),
    primary key (user_id)
) engine = InnoDB;

-- 用户的角色归属：内核只锚定 ADMIN（首启管理员）；其余角色由 rbac 插件同步
create table if not exists sys_user_role (
    id        bigint      not null auto_increment,
    user_id   bigint      not null,
    role_code varchar(64) not null,
    primary key (id),
    unique key uk_sys_user_role (user_id, role_code)
) engine = InnoDB;

-- 部门字典（平台级）：`sys_user.department` 存**部门名**；这张表是可选项来源与维护入口
-- （「系统设置 › 部门管理」页维护）。不做层级——需要分级时另加扩展表，不改本表。
create table if not exists sys_department (
    id          bigint       not null auto_increment,
    name        varchar(64)  not null,
    description varchar(255),
    sort_order  int          not null default 0,
    create_time datetime(6),
    update_time datetime(6),
    primary key (id),
    unique key uk_sys_department_name (name)
) engine = InnoDB;

-- 平台配置：键 → 值（字符串表，加一项配置不必改表结构）
create table if not exists sys_config (
    config_key   varchar(128)  not null,
    -- 配置值可能是 data URL（系统 Logo），给足空间
    config_value mediumtext,
    primary key (config_key)
) engine = InnoDB;

-- 编辑器上传（插图 / 任意格式附件）：长随机 token → 存储键；`/api/v1/public/files/{token}` 匿名取
create table if not exists sys_upload (
    token        varchar(64)  not null,
    stored_key   varchar(512) not null,
    filename     varchar(255),
    content_type varchar(128),
    size         bigint       not null default 0,
    creator      varchar(64),
    create_time  varchar(32),
    primary key (token)
) engine = InnoDB;

-- 菜单配置：对清单贡献的菜单做平台级微调（改名 / 换图标 / 调顺序 / 隐藏）。
-- 只存「覆盖值」——菜单本身仍在插件清单里，删掉某行即回到清单默认。
create table if not exists sys_menu_config (
    menu_key    varchar(128) not null,
    title       varchar(128),
    icon        varchar(128),
    order_index int,
    visible     tinyint      not null default 1,
    primary key (menu_key)
) engine = InnoDB;

-- 布局方案（S-58 / 08_布局方案.md + 09_布局配置.md）：**布局是数据，不是写死的代码**。
-- 一行 = 一套方案；payload 是该方案的完整编排 JSON（形态 kind / 区域 regions / 交互 interactions / 首页 home）。
-- scope 是生效优先级的一档：PLATFORM（出厂默认）> ROLE（按岗位）> PROJECT（按项目）> USER（个人偏好），
-- 解析时取**命中用户上下文的最具体一档**（09 §三）。
-- owner 用**字符串标识**而非角色/用户/项目的数字 id：ROLE 档写成 "role:ADMIN"（用角色 code，
-- 不依赖 rbac 插件的表——它可被禁用，内核不能因此崩）、PROJECT 档 "project:3"、USER 档 "user:12"、PLATFORM 为空。
-- client 是端维度（pc/mobile/app，18 册多端兼容）：同一用户在不同端各持一份生效方案。
create table if not exists sys_layout_scheme (
    id          bigint       not null auto_increment,
    code        varchar(128) not null,
    name        varchar(128) not null,
    client      varchar(32)  not null default 'pc',
    scope       varchar(32)  not null default 'PLATFORM',
    owner       varchar(128),
    payload     mediumtext   not null,
    is_default  tinyint      not null default 0,
    builtin     tinyint      not null default 0,
    create_time datetime,
    update_time datetime,
    primary key (id),
    unique key uk_layout_scheme_code (code)
) engine = InnoDB;

-- 项目级配置：`sys_config` 的**项目维度**版本（同形，按 project_id 隔离）。
-- 目前承载「项目级对象存储」（`storage.*` 同键空间，空值回落全局）；加一项项目配置不必改表结构。
create table if not exists sys_project_config (
    project_id   bigint       not null,
    config_key   varchar(128) not null,
    config_value mediumtext,
    primary key (project_id, config_key)
) engine = InnoDB;

-- 被测系统（SUT）：工作空间的顶层维度，一个系统下挂多个项目。
create table if not exists sys_system (
    id          bigint       not null auto_increment,
    name        varchar(128) not null,
    code        varchar(64)  not null,
    description varchar(512),
    status      varchar(32)  not null default 'ACTIVE',
    owner_id    bigint,
    create_time datetime(6),
    update_time datetime(6),
    is_deleted  tinyint      not null default 0,
    primary key (id),
    unique key uk_sys_system_code (code)
) engine = InnoDB;

-- 项目：数据隔离与授权的最小单元，属于某个被测系统。
create table if not exists sys_project (
    id          bigint       not null auto_increment,
    system_id   bigint       not null,
    name        varchar(128) not null,
    slug        varchar(64)  not null,
    description varchar(512),
    visibility  varchar(16)  not null default 'PUBLIC',
    status      varchar(32)  not null default 'ACTIVE',
    owner_id    bigint,
    create_time datetime(6),
    update_time datetime(6),
    is_deleted  tinyint      not null default 0,
    primary key (id),
    unique key uk_sys_project_slug (slug),
    key idx_sys_project_system (system_id)
) engine = InnoDB;

-- 项目**迭代**（时间盒 / 交付线）：项目级；资源（计划 / 记录 / 报告 / 缺陷）可归属某迭代。
create table if not exists sys_project_iteration (
    id          bigint       not null auto_increment,
    project_id  bigint       not null,
    name        varchar(200) not null,
    code        varchar(64),
    goal        varchar(1000),
    start_date  datetime(6),
    end_date    datetime(6),
    status      varchar(32)  not null default 'PLANNED',
    create_time datetime(6),
    update_time datetime(6),
    is_deleted  tinyint      not null default 0,
    primary key (id),
    key idx_sys_project_iteration (project_id, is_deleted)
) engine = InnoDB;

-- 项目成员与项目角色：MAINTAINER / CONTRIBUTOR / VIEWER
create table if not exists sys_project_member (
    id           bigint      not null auto_increment,
    project_id   bigint      not null,
    user_id      bigint      not null,
    project_role varchar(32) not null default 'CONTRIBUTOR',
    create_time  datetime(6),
    primary key (id),
    unique key uk_sys_project_member (project_id, user_id)
) engine = InnoDB;

-- 项目角色：**项目范围**的角色，可挂「项目权限点」。用户在某项目的有效权限 =
-- 其系统角色的权限点 ∪ 其项目角色的权限点（见 security/RoleAuthorities）。
create table if not exists sys_project_role (
    id          bigint       not null auto_increment,
    code        varchar(64)  not null,
    name        varchar(64)  not null,
    description varchar(255),
    builtin     tinyint      not null default 0,
    primary key (id),
    unique key uk_sys_project_role_code (code)
) engine = InnoDB;

-- 项目角色 → 权限点（多对多）；分配权限时按 role_code 全量替换
create table if not exists sys_project_role_permission (
    id              bigint      not null auto_increment,
    role_code       varchar(64) not null,
    permission_code varchar(128) not null,
    primary key (id),
    unique key uk_sys_project_role_permission (role_code, permission_code)
) engine = InnoDB;

-- 内置项目角色先补齐
insert ignore into sys_project_role (code, name, description, builtin) values
    ('MAINTAINER', '项目维护者', '可修改项目、管理成员，默认拥有项目内的全部权限', 1);
insert ignore into sys_project_role (code, name, description, builtin) values
    ('CONTRIBUTOR', '项目成员', '可读写项目内的业务数据', 1);
insert ignore into sys_project_role (code, name, description, builtin) values
    ('VIEWER', '项目只读', '只读项目内的数据，不能修改', 1);

-- ===== 登录方式（SSO，平台级）=====

-- OAuth2/OIDC（含 GitHub/GitLab/Google/企业微信/钉钉/飞书 预设）/ LDAP/AD / SAML 2.0。
-- 固定列而非 JSON blob——配置页就是一组带标签的输入框，易懂。
create table if not exists sys_login_provider (
    id                   bigint       not null auto_increment,
    type                 varchar(32)  not null,
    name                 varchar(128) not null,
    enabled              tinyint      not null default 1,
    order_index          int          not null default 0,
    client_id            varchar(255),
    client_secret        varchar(512),
    authorize_url        varchar(1000),
    token_url            varchar(1000),
    userinfo_url         varchar(1000),
    scopes               varchar(512),
    ldap_url             varchar(500),
    ldap_base_dn         varchar(255),
    ldap_user_dn_pattern varchar(512),
    ldap_attr_username   varchar(64),
    ldap_attr_email      varchar(64),
    saml_idp_sso_url     varchar(1000),
    saml_idp_cert        text,
    saml_sp_entity_id    varchar(255),
    auto_create          tinyint      not null default 1,
    create_time          datetime(6),
    update_time          datetime(6),
    is_deleted           tinyint      not null default 0,
    primary key (id),
    key idx_sys_login_provider (enabled, order_index)
) engine = InnoDB;

-- 外部身份 ↔ 本地用户链接：避免重复建号；同一人可绑多个 IdP
create table if not exists sys_user_identity (
    provider_id bigint      not null,
    external_id varchar(255) not null,
    user_id     bigint      not null,
    create_time datetime(6),
    primary key (provider_id, external_id),
    key idx_sys_user_identity_user (user_id)
) engine = InnoDB;

-- 定时任务「上次触发」水位（epoch 毫秒文本）：把每个任务的到点判定**持久化**——重启后不丢、也不重复触发
create table if not exists sys_scheduled_run (
    task_key  varchar(128) not null,
    last_fire varchar(32),
    primary key (task_key)
) engine = InnoDB;

-- 调度器**租约**：多实例部署时，抢到租约的实例才是「主」、才跑定时任务（其余实例空转等待）
create table if not exists sys_scheduler_lease (
    name        varchar(32)  not null,
    owner       varchar(128),
    expire_time varchar(32),
    primary key (name)
) engine = InnoDB;

-- 测试流程规范：规范档（全局 GLOBAL / 项目 PROJECT × 工作类型）。建表只建不改。
create table if not exists pm_policy_profile (
    id          bigint      not null auto_increment,
    scope       varchar(32) not null,               -- GLOBAL | PROJECT
    project_id  bigint,                             -- scope=PROJECT 时必填
    work_type   varchar(32),                        -- 工作类型（scope=PROJECT 时可指定；为空表示该项目全部类型）
    name        varchar(128) not null,
    enabled     tinyint     not null default 1,
    create_time datetime(6),
    update_time datetime(6),
    primary key (id),
    key idx_pm_policy_profile_scope (scope, project_id, work_type)
) engine = InnoDB;

-- 测试流程规范：规则（属于某个规范档，由内置谓词库求值）
create table if not exists pm_policy_rule (
    id          bigint      not null auto_increment,
    profile_id  bigint      not null,
    code        varchar(128) not null,               -- 规则码，如 defect.transition.verified.requireCase
    type        varchar(32) not null,                -- MANDATORY / GATE / TRANSITION / REVIEW
    target      varchar(128) not null,               -- 作用对象：实体 + 动作，如 defect:transition
    predicate   varchar(128) not null,               -- 内置谓词名（白名单），如 requiredField
    params      text,                                -- 谓词参数 JSON
    strictness  varchar(16) not null,                -- WARN | BLOCK
    message     varchar(512),                        -- 违规提示文案
    doc_url     varchar(512),                        -- 规范条目链接（可选）
    enabled     tinyint     not null default 1,
    create_time datetime(6),
    update_time datetime(6),
    primary key (id),
    key idx_pm_policy_rule_profile (profile_id, enabled)
) engine = InnoDB;

-- 测试流程规范：违规留痕（WARN 也留痕，对齐 ALCOA「可归因 / 同步记录」）
create table if not exists pm_policy_violation (
    id          bigint      not null auto_increment,
    rule_code   varchar(128) not null,
    subject     varchar(64),                           -- 被操作实体，如 defect
    subject_id  varchar(64),                           -- 被操作实体 id
    action      varchar(64),                           -- 动作，如 create / transition
    outcome     varchar(32) not null,                  -- WARN | BLOCK_ALLOWED | BLOCKED
    user_id     varchar(128),
    project_id  bigint,
    work_type   varchar(32),
    detail      text,                                  -- 违规细节（JSON）
    create_time datetime(6),
    primary key (id),
    key idx_pm_policy_violation_create (create_time),
    key idx_pm_policy_violation_subject (subject, subject_id)
) engine = InnoDB;

-- 站内消息中心（S-79）：收件侧消息，**写入方唯一**＝内核 NotifyKit（各域声明事件、统一落此表）
create table if not exists me_message (
    id            bigint       not null auto_increment,
    recipient_id  bigint       not null,             -- 收件人（sys_user.id）
    category      varchar(64)  not null,             -- 事件类别码（与通知目录一脉）
    title         varchar(255) not null,
    body          text,                              -- 正文（可选）
    target_type   varchar(32),                       -- 目标实体类型，如 defect / execution
    target_id     varchar(64),                       -- 目标实体 id
    project_id    bigint,                            -- 目标所属项目（跨工作空间跳转用；可空）
    work_type     varchar(32),                       -- 目标所属工作类型（可空）
    read_at       varchar(32),                       -- 已读时间；null＝未读
    create_time   varchar(32),
    primary key (id),
    key idx_me_message_recipient (recipient_id, read_at, create_time)
) engine = InnoDB;

-- 通知偏好（S-79）：用户 × 事件类别，站内 / 邮件 开关（用户级）
create table if not exists me_message_pref (
    id        bigint      not null auto_increment,
    user_id   bigint      not null,
    category  varchar(64) not null,
    inapp     tinyint     not null default 1,        -- 站内消息 开 / 关
    email     tinyint     not null default 0,        -- 邮件 开 / 关
    primary key (id),
    unique key uk_me_message_pref (user_id, category)
) engine = InnoDB;

-- 工作类型取值集（S-86 P0 数据化）：真源表。code 与 ProjectResolver.WORK_TYPES 兜底逐字一致；
-- category（TEST/DEV/OPS）用于分组展示与统计口径；enabled=0 的类型不出现也不可选。
create table if not exists sys_work_type (
    code        varchar(32) primary key,
    name        varchar(64) not null,
    icon        varchar(64),
    category    varchar(16) not null default 'TEST',
    entry_path  varchar(128),
    order_index int         not null default 0,
    enabled     tinyint     not null default 1
) engine = InnoDB;

-- 运维中心插件（MySQL 方言）。
-- 结构说明见 schema-sqlite.sql（同一份注释不重复），设计决策见
-- .claude/decisions/2026-10-17-运维中心完全重新设计评审.md

-- 设备类型（S-189）：一台「设备」是什么。**数据化**（遵「不硬编码」）——
-- 原 `ops_node.kind` 只有 LOCAL/REMOTE 两个硬编码值，加不了「容器集群」「服务器」这类新类型。
-- `builtin=1` 的是内置**五种**（其中「平台本机」不可删——它是本机同步执行的唯一入口），用户可自建类型。
create table if not exists ops_device_type (
    id           bigint        not null auto_increment,
    name         varchar(64)   not null,
    -- 用途标识（MOCK/PERF/MIDDLEWARE…，可自定义）：查找资源时按它过滤（与 ops_pool.domains 同一套词表）
    domain       varchar(32),
    -- 接入方式：SSH/AGENT/DOCKER/K8S…由类型声明
    access       varchar(16),
    -- **是否本机同步执行**（S-227）：1 = 平台本机，起子进程同步跑；0 = 走 agent 的 PULL 通道。
    -- 此前写死在代码里（LOCAL_ACCESSES = {"LOCAL"}）——用户自定义一种接入方式后平台就不认。
    -- 故**随类型数据化**：「哪种接入方式在本机同步执行」是类型的属性。
    local_exec   tinyint       not null default 0,
    -- 接入参数模板（JSON 对象字符串）：{字段名: 说明}
    param_schema longtext,
    builtin      tinyint       not null default 0,
    description  varchar(512),
    create_time  varchar(32),
    update_time  varchar(32),
    primary key (id),
    unique key uk_ops_device_type_name (name)
) engine = innodb default charset = utf8mb4;

create table if not exists ops_node (
    id           bigint        not null auto_increment,
    name         varchar(128)  not null,
    -- **设备类型**（S-189）：指 ops_device_type.name；取代原 `kind`（LOCAL/REMOTE 两个硬编码值）。
    device_type  varchar(64)   not null default '服务器',
    -- 该设备的接入参数（JSON 对象字符串，字段由设备类型的 param_schema 声明）
    device_params longtext,
    address      varchar(255),
    tags         varchar(512),
    description  varchar(512),
    -- ONLINE / OFFLINE / UNKNOWN
    status       varchar(16)   not null default 'UNKNOWN',
    last_seen    varchar(32),
    create_time  varchar(32),
    update_time  varchar(32),
    primary key (id),
    unique key uk_ops_node_name (name)
) engine = innodb default charset = utf8mb4;

create table if not exists ops_action (
    id           bigint        not null auto_increment,
    -- **稳定键**（S-234 P2）：外部引用用它，**不随显示名变**。
    -- 此前 mock 侧靠**中文显示名**（「挡板部署」）反查这条动作——后端改名 / 换语言即静默断链，
    -- 且状态回写还靠 `actionName.includes('停止')` 猜语义。改为按 code 引用。
    -- 空 = 自建动作（没有稳定键，按名引用）。
    code         varchar(64),
    name         varchar(128)  not null,
    -- COMMAND（裸命令）/ DEPLOY（部署组件）/ CHECK（环境检查）
    kind         varchar(16)   not null default 'COMMAND',
    category     varchar(64),
    description  varchar(512),
    -- 使用示例（S-277 P2b）：Markdown 代码块——「从模板新建」时预填进步骤命令
    example      text,
    command      longtext      not null,
    stop_command longtext,
    -- **脚本类型**（S-227）：SHELL / BASH / PYTHON / GROOVY / POWERSHELL。
    -- 缺省 SHELL ⇒ 存量行零迁移、行为不变。
    interpreter varchar(16)   not null default 'SHELL',
    -- **引用的制品**（S-234 P1）：这条动作基于哪个包（挡板运行时等）。
    -- 空 = 纯命令动作（不涉及制品）。非空 ⇒ 制品被删时**拒删**（引用保护），
    -- 且令牌与文件名可**自动带出**到参数声明（不用手抄）。
    artifact_id  bigint,
    -- **动作的语义效果**（S-234 P2）：START（把东西起起来）/ STOP（把它停下来）/ NONE（其它）。
    -- **为什么要有它**：此前 mock 侧判「这次是停止还是启动」靠
    -- `actionName.includes('停止')` ——**靠中文字符串猜语义**，改个名就错。
    -- 声明成数据后，调用方读这个字段，不再猜。
    effect        varchar(16)   not null default 'NONE',
    -- JSON 数组 [{name, required, defaultValue}]
    params       longtext,
    default_port integer,
    config       longtext,
    -- **内置标记**（S-234 P2）：1 = 平台内置（可改不可删）。
    -- 此前「是不是内置」靠 `category='内置'` 这个**中文字符串**判——而设备类型与解释器
    -- 都已有 `builtin` 列，动作独缺（内置不可改这条规则在动作上没实现）。
    builtin      tinyint       not null default 0,
    create_time  varchar(32),
    update_time  varchar(32),
    primary key (id),
    key idx_ops_action_kind (kind),
    -- 稳定键唯一（MySQL 的唯一索引允许多个 NULL ⇒ 自建动作（code 为空）不受约束）
    unique key uk_ops_action_code (code)
) engine = innodb default charset = utf8mb4;

-- ============ 脚本解释器（S-227：解释器清单**数据化**）============
-- code（标识）/ name（显示名）/ extension（脚本文件扩展名）/
-- **command（命令模板，`{file}` 是脚本路径占位符）** / builtin（内置标记）。
-- 加一种解释器只加一行数据，不必改代码重新发版。
create table if not exists ops_interpreter (
    id          bigint        not null auto_increment,
    code        varchar(32)   not null,
    name        varchar(64)   not null,
    extension   varchar(16),
    command     varchar(512)  not null,
    builtin     tinyint       not null default 0,
    description varchar(512),
    create_time varchar(32),
    update_time varchar(32),
    primary key (id),
    unique key uk_ops_interpreter_code (code)
) engine = innodb default charset = utf8mb4;

create table if not exists ops_pipeline (
    id           bigint       not null auto_increment,
    name         varchar(128) not null,
    description  varchar(512),
    -- JSON 数组：[{actionId, actionName, seq, targetType: NODE|TAGS, target,
    --               params, timeoutSec, onError, parallelGroup, captureVar}]
    steps        longtext,
    -- JSON 数组 [{name, required, defaultValue}]
    inputs       longtext,
    create_time  varchar(32),
    update_time  varchar(32),
    is_deleted   integer      not null default 0,
    primary key (id)
) engine = innodb default charset = utf8mb4;

create table if not exists ops_run (
    id            bigint       not null auto_increment,
    pipeline_id   bigint       not null,
    pipeline_name varchar(128),
    -- RUNNING / SUCCESS / FAILED / PARTIAL
    status        varchar(16)  not null default 'RUNNING',
    -- JSON 数组 [{seq, actionName, targetName, command, status, exitCode,
    --              output, startTime, endTime}]
    results       longtext,
    passed        integer      not null default 0,
    failed        integer      not null default 0,
    trigger_by    varchar(64),
    start_time    varchar(32),
    end_time      varchar(32),
    primary key (id),
    key idx_ops_run_pipeline (pipeline_id, id)
) engine = innodb default charset = utf8mb4;

-- 资源池（S-98 阶段①）：平台级的**一组机器**——跨域（压测执行机 / 挡板环境 / 中间件…）**统一**在此管理。
-- 域**引用**池（记 pool_id），不各建一套；`form` 决定怎么放（容器 / 虚机 / 只登记）；`domains` 标用途（多值）。
-- **软删**（P5/S-215 统一 perf 语义）：唯一键带 is_deleted，软删行改名 `name#deleted-<id>` 释放键。
create table if not exists ops_pool (
    id          bigint       not null auto_increment,
    name        varchar(128) not null,
    -- CONTAINER / VM / NONE（NONE=只登记不部署，如外部挡板）
    `form`      varchar(16)  not null default 'VM',
    -- 资源可见域（S-98a）：本池服务哪几类用途（PERF / MOCK / MIDDLEWARE…，**逗号分隔**，**空＝通用**）。
    -- 建议集见 sys_config `ops.pool.domains`。域查资源按「含自己 或 为空」过滤。
    domains     varchar(128),
    -- 成员空间（P5/S-215）：PERF 池成员 = 执行机（executor_node），其余 = 部署目标机（ops_node）；
    -- domains 含 PERF ⇒ EXECUTOR。混合 MOCK+PERF 的池创建即拒。
    node_kind   varchar(16)  not null default 'OPS',
    -- 作用域（S-98 §2.1）：PLATFORM（全平台）/ PROJECT（某项目）/ TYPE（项目 × 类型，私有）。
    -- 私有档记归属：PROJECT → project_id；TYPE → project_id + work_type；PLATFORM 两列皆空。
    scope       varchar(16)  not null default 'PLATFORM',
    project_id  bigint,
    work_type   varchar(32),
    description varchar(512),
    is_deleted  tinyint      not null default 0,
    create_time varchar(32),
    update_time varchar(32),
    primary key (id),
    unique key uk_ops_pool_name (name, is_deleted)
) engine = innodb default charset = utf8mb4;

-- 池成员：池 → 机器（`ops_node.id` 或 PERF 池的 `executor_node.id`，见 node_kind）。一台机器可属多池。
create table if not exists ops_pool_node (
    pool_id bigint not null,
    node_id bigint not null,
    -- 成员角色（P5/S-215）：perf 主从 CONTROLLER = 控制机，其余恒 WORKER
    role    varchar(16) not null default 'WORKER',
    primary key (pool_id, node_id)
) engine = innodb default charset = utf8mb4;

-- perf 域的**调度语义**（P5/S-215 扩展表，放 ops 域——池 CRUD 一条 API 写全，perf 只读）。
create table if not exists ops_pool_sched (
    pool_id         bigint not null,
    mode            varchar(16) not null default 'DIRECT',
    strategy        varchar(16) not null default 'LEAST_BUSY',
    max_concurrency int    not null default 0,
    primary key (pool_id)
) engine = innodb default charset = utf8mb4;

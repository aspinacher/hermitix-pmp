-- 性能场景（MySQL 方言）。按工作类型拆分的「用例/场景」模块；数据按工作空间隔离（project_id + work_type）。

-- 压测场景：只是脚本与压力配置的**容器**（名称 / 标签 / 描述）——压力参数（并发/时长/TPS）
-- 属于场景内的线程组（见 perf_group_pressure），不落在场景本身（参照 MeterSphere）。
create table if not exists perf_scenario (
    id          bigint       not null auto_increment,
    project_id  bigint       not null,
    work_type   varchar(32)  not null,
    name        varchar(200) not null,
    description varchar(2000),
    -- 压测引擎（S-64）：值＝引擎 id（jmeter/k6/gatling/locust/自定义）；清单数据化于 sys_config perf.engines
    engine      varchar(64),
    script_path  varchar(200),
    creator     varchar(64),
    create_time datetime(6),
    update_time datetime(6),
    is_deleted  tinyint      not null default 0,
    primary key (id),
    key idx_perf_scenario_scope (project_id, work_type),
    -- 脚本名**项目 × 类型内唯一**（S-149）；软删时把 name 改写成 `name#deleted#<id>`（见 scenario.softDelete）
    unique key uk_perf_scenario_name (project_id, work_type, name, is_deleted)
) engine = InnoDB;

-- 项目的测试目的字典（S-100，2026-10-27，项目维度）：每个项目一套；**编排**的「测试目的」从此表选（S-138）。
-- 不加唯一键——软删行不占名（避开「软删占唯一键」那类坑）；重名在代码里按 is_deleted = 0 判。
-- **双用途**（S-228）：project_id > 0 是项目字典行；project_id = 0 是**平台级测试目的库**的库行
-- （照全局资源池 project_id=0 的哨兵先例），项目经 `/test-purposes/import` 从库里**复制**成项目行。
create table if not exists perf_test_purpose (
    id          bigint       not null auto_increment,
    project_id  bigint       not null,
    name        varchar(100) not null,
    description varchar(500),
    order_index int          not null default 0,
    library_id  bigint,
    create_time datetime(6),
    update_time datetime(6),
    is_deleted  tinyint      not null default 0,
    primary key (id),
    key idx_perf_test_purpose_project (project_id, is_deleted)
) engine = InnoDB;

-- 压测场景的文件（JMeter 脚本 / 参数化数据 / 扩展 jar）：大文件落磁盘，库里只记元信息
create table if not exists perf_scenario_file (
    id          bigint      not null auto_increment,
    project_id  bigint      not null,
    work_type   varchar(32) not null,
    scenario_id bigint      not null,
    -- JMX（脚本）/ DATA（参数化）/ JAR（扩展）
    kind        varchar(16) not null default 'JMX',
    filename    varchar(255) not null,
    stored_path varchar(512) not null,
    size        bigint,
    creator     varchar(64),
    create_time datetime(6),
    primary key (id),
    key idx_perf_file_scenario (scenario_id)
) engine = InnoDB;

-- 压测执行（启动压测时登记一条；真正的压测由执行节点消费）
create table if not exists perf_execution (
    id           bigint       not null auto_increment,
    project_id   bigint       not null,
    work_type    varchar(32)  not null,
    scenario_id  bigint       not null,
    -- 归属的**编排运行**（S-154）：一次编排跑出的若干执行共享它（记录归属编排，不再归属脚本）；
    -- 直接执行脚本（`/scenarios/{id}/start`）无编排，为空
    plan_run_id  bigint,
    -- 引擎分配（S-133 P3）：编排解析后的**引擎 id**（空 = 回落场景自身 engine）
    engine       varchar(64),
    -- 运行时版本（S-133 P3）：编排解析后的 JDK / Node 安装目录名（空 = 回落场景自身）
    runtime      varchar(64),
    -- 统一延时启动(秒)（S-133 P3）：编排解析后的**开始前等待**（组 + 场景延时之和）
    delay_sec    int          not null default 0,
    -- 资源池（S-133 P3）：编排解析后的**执行池**（空 = 回落场景自身的池引用）
    pool_id      bigint,
    -- 执行机（S-192）：**领取它的节点 id + 名字快照**。领取时落；名字存快照是因为
    -- 认领行（perf_execution_node）在回传时会被删、且节点本身可能后被删——记录要能自证「谁跑的」
    node_id      bigint,
    node_name    varchar(128),
    users        int,
    duration_sec int,
    -- PENDING（待执行）/ RUNNING / DONE / FAILED
    status       varchar(16)  not null default 'PENDING',
    note         varchar(512),
    operator     varchar(64),
    start_time   datetime(6),
    end_time     datetime(6),
    create_time  datetime(6),
    primary key (id),
    key idx_perf_execution_scenario (scenario_id),
    key idx_perf_execution_run (plan_run_id)
) engine = InnoDB;

-- 场景级环境变量（注入压测执行机）
create table if not exists perf_scenario_env (
    id          bigint       not null auto_increment,
    scenario_id bigint       not null,
    env_key     varchar(128) not null,
    env_value   varchar(1024),
    create_time datetime(6),
    primary key (id),
    unique key uk_perf_scenario_env (scenario_id, env_key)
) engine = InnoDB;

-- JMeter 脚本版本：每次保存/上传脚本记一版，可查看与回滚
create table if not exists perf_script_version (
    id          bigint       not null auto_increment,
    scenario_id bigint       not null,
    version     int          not null,
    filename    varchar(255) not null,
    stored_path varchar(512) not null,
    note        varchar(512),
    creator     varchar(64),
    create_time datetime(6),
    primary key (id),
    key idx_perf_script_version (scenario_id, version)
) engine = InnoDB;

-- 场景的**生效脚本版本指针**（S-18）：切版本＝改这根指针、不落新版本；缺行＝回落「最新版本」。
create table if not exists perf_scenario_active_script (
    scenario_id bigint      not null,
    version_id  bigint      not null,
    update_time varchar(32),
    primary key (scenario_id)
) engine = InnoDB;

-- 脚本「工作副本」（S-103）：编辑改动先落这里、不产生版本；点「保存」才成版本。
create table if not exists perf_scenario_script_draft (
    scenario_id bigint       not null,
    filename    varchar(255),
    content     mediumtext,
    update_time varchar(32),
    primary key (scenario_id)
) engine = InnoDB;

-- ===== 场景设计：线程组 / 参数 / 数据文件规则 =====

-- 从 .jmx 解析出的线程组；selected 决定哪些参与压测
create table if not exists perf_thread_group (
    id           bigint       not null auto_increment,
    scenario_id  bigint       not null,
    name         varchar(200) not null,
    num_threads  int,
    ramp_up_sec  int,
    duration_sec int,
    selected     tinyint      not null default 1,
    order_index  int          not null default 0,
    primary key (id),
    key idx_perf_tg_scenario (scenario_id)
) engine = InnoDB;



-- ===== 压测执行：各线程组参数 + 执行选项 =====

create table if not exists perf_execution_group (
    id           bigint       not null auto_increment,
    execution_id bigint       not null,
    group_name   varchar(200) not null,
    users        int,
    ramp_up_sec  int,
    duration_sec int,
    -- ITERATION（按迭代次数）/ DURATION（按持续时间）
    mode         varchar(16)  not null default 'ITERATION',
    loops        int,
    -- 延时启动（秒）
    delay_sec    int,
    on_error     varchar(24)  not null default 'CONTINUE',
    primary key (id),
    key idx_perf_eg_exec (execution_id)
) engine = InnoDB;

create table if not exists perf_execution_option (
    id           bigint      not null auto_increment,
    execution_id bigint      not null,
    parallel     tinyint     not null default 0,
    on_error     varchar(16) not null default 'CONTINUE',
    primary key (id),
    unique key uk_perf_exec_option (execution_id)
) engine = InnoDB;

-- ===== 压测计划：编排多个场景按序执行 =====

create table if not exists perf_plan (
    id              bigint       not null auto_increment,
    project_id      bigint       not null,
    work_type       varchar(32)  not null,
    name            varchar(200) not null,
    description     varchar(512),
    -- 测试目的（本项目字典的策略名，S-138）：整块从场景迁到编排——一次编排一种策略
    purpose       varchar(64),
    trigger_type    varchar(16)  not null default 'MANUAL',
    cron_expression varchar(128),
    -- 指定时间运行（trigger_type = ONCE）
    scheduled_at    datetime(6),
    status          varchar(16)  not null default 'DRAFT',
    creator         varchar(64),
    create_time     datetime(6),
    update_time     datetime(6),
    primary key (id),
    key idx_perf_plan_scope (project_id, work_type)
) engine = InnoDB;

-- 测试**场景**（S-160）：**独立于编排**的实体——可被多个编排引用。
-- 原「编排内的场景组」与编排脱开：去掉 plan_id / order_index / mode / wait_sec
-- （「在这场编排里排第几、与前一个场景串还是并行」属**编排**，见 perf_orch_scene），
-- 场景自身只留「有哪些脚本 + 场景级引擎·运行时·池·延时」。
create table if not exists perf_plan_group (
    id          bigint       not null auto_increment,
    project_id  bigint       not null,
    work_type   varchar(32)  not null,
    name        varchar(200) not null,
    description varchar(512),
    -- 场景**内脚本**的串 / 并行（S-142 P2）：0 = 串行（默认）/ 1 = 并行（待多引擎并发，执行时显式拒绝）
    script_parallel tinyint  not null default 0,
    -- 引擎分配（场景级，S-133）：空 = 继承编排默认；压测引擎 id（见 sys_config perf.engines）
    engine      varchar(64),
    -- 运行时版本（场景级，S-133）：JDK / Node 安装目录名（随引擎）；空 = 继承
    runtime     varchar(64),
    -- 资源池（场景级，S-133）：空 = 继承编排默认 / 场景自身
    pool_id     bigint,
    -- 绑定的**监控拓扑节点**（S-198）：空 = 不采集。按**节点 id** 引用——拓扑是增量 CRUD、id 稳定，
    -- 绑到任一节点即采集该节点**子树**下的全部主机（宿主节点/模块/系统皆可绑）
    monitor_node_id bigint,
    -- 统一延时启动(秒)：本场景整体晚多少秒开始（其下脚本顺延）
    delay_sec   int          not null default 0,
    creator     varchar(64),
    create_time datetime(6),
    update_time datetime(6),
    primary key (id),
    key idx_perf_plan_group (project_id, work_type)
) engine = InnoDB;

-- 场景内的**脚本行**（S-160：父＝**场景** `perf_plan_group`，不再是编排）
create table if not exists perf_plan_step (
    id           bigint      not null auto_increment,
    order_index  int         not null default 0,
    scenario_id  bigint      not null,
    -- 所属**场景**（perf_plan_group.id）
    group_id     bigint      not null,
    -- 引擎分配（脚本级，S-133）：空 = 继承场景 / 编排默认
    engine       varchar(64),
    -- 运行时版本（脚本级，S-133）：JDK / Node 安装目录名；空 = 继承场景
    runtime      varchar(64),
    -- 资源池（脚本级，S-133）：空 = 继承场景 / 编排默认
    pool_id      bigint,
    -- 统一延时启动(秒)：本脚本整体晚多少秒开始
    delay_sec    int         not null default 0,
    -- 该脚本内各线程组并行（1）/ 顺序（0）执行
    parallel     int         not null default 1,
    wait_sec     int         not null default 0,
    primary key (id),
    key idx_perf_step_scene (group_id, order_index)
) engine = InnoDB;

-- 编排 → 场景的**引用**（S-160）：一场编排按 `order_index` 依次跑这些场景。
-- `mode` / `wait_sec` 是**位置属性**（与前一个场景串还是并行、等多久），故放这里，不放在场景上
-- ——同一个场景进不同的编排，位置可以不同。
create table if not exists perf_orch_scene (
    id          bigint      not null auto_increment,
    plan_id     bigint      not null,
    group_id    bigint      not null,
    order_index int         not null default 0,
    -- SERIAL（等前一个场景跑完）/ PARALLEL（与前一个场景并行，待多引擎并发）
    mode        varchar(16) not null default 'SERIAL',
    wait_sec    int         not null default 0,
    primary key (id),
    key idx_perf_orch_scene (plan_id, order_index)
) engine = InnoDB;

create table if not exists perf_plan_run (
    id           bigint      not null auto_increment,
    plan_id      bigint      not null,
    trigger_type varchar(16),
    status       varchar(16) not null default 'PENDING',
    operator     varchar(64),
    start_time   datetime(6),
    create_time  datetime(6),
    primary key (id),
    key idx_perf_plan_run (plan_id)
) engine = InnoDB;

-- 场景级「压力配置」：每个线程组一条（迭代次数 / 持续时间、延时启动、取样器出错处理）
create table if not exists perf_group_pressure (
    id           bigint       not null auto_increment,
    scenario_id  bigint       not null,
    group_name   varchar(200) not null,
    users        int,
    mode         varchar(16)  not null default 'ITERATION',
    loops        int,
    duration_sec int,
    ramp_up_sec  int,
    delay_sec    int,
    on_error     varchar(24)  not null default 'CONTINUE',
    update_time  datetime(6),
    primary key (id),
    unique key uk_perf_group_pressure (scenario_id, group_name)
) engine = InnoDB;

-- 计划步骤下的线程组配置（含执行完后的等待时长）
create table if not exists perf_plan_step_group (
    id           bigint       not null auto_increment,
    step_id      bigint       not null,
    order_index  int          not null default 0,
    group_name   varchar(200) not null,
    -- 引擎分配（单元级，S-133）：空 = 继承场景 / 场景组 / 编排默认
    engine       varchar(64),
    users        int,
    mode         varchar(16)  not null default 'ITERATION',
    loops        int,
    duration_sec int,
    ramp_up_sec  int,
    delay_sec    int,
    wait_sec     int          not null default 0,
    on_error     varchar(24)  not null default 'CONTINUE',
    primary key (id),
    key idx_perf_step_group (step_id, order_index)
) engine = InnoDB;

-- ===== 压测结果回收与报告 =====
-- 执行报告：一次执行一行（1:1 perf_execution）。执行节点（executor）跑完后把结果回传到
-- `POST .../executions/{id}/report`，聚合后落这三张表；报告页只读它们。

create table if not exists perf_report (
    id              bigint       not null auto_increment,
    project_id      bigint       not null,
    work_type       varchar(32)  not null,
    execution_id    bigint       not null,
    scenario_id     bigint,
    scenario_name   varchar(200),
    status          varchar(32),
    start_time      datetime(6),
    end_time        datetime(6),
    duration_ms     bigint,
    total_samples   bigint,
    success_samples bigint,
    fail_samples    bigint,
    error_rate      double,
    avg_rt          double,
    min_rt          double,
    max_rt          double,
    median_rt       double,
    p90_rt          double,
    p95_rt          double,
    p99_rt          double,
    avg_tps         double,
    max_tps         double,
    sent_kb         double,
    received_kb     double,
    create_time     datetime(6),
    update_time     datetime(6),
    primary key (id),
    unique key uk_perf_report_execution (execution_id),
    key idx_perf_report_scope (project_id, work_type)
) engine = InnoDB;

create table if not exists perf_report_sampler (
    id         bigint       not null auto_increment,
    report_id  bigint       not null,
    label      varchar(200) not null,
    samples    bigint,
    failures   bigint,
    error_rate double,
    avg_rt     double,
    min_rt     double,
    max_rt     double,
    median_rt  double,
    p90_rt     double,
    p95_rt     double,
    p99_rt     double,
    avg_tps    double,
    primary key (id),
    key idx_perf_report_sampler (report_id)
) engine = InnoDB;

create table if not exists perf_report_error (
    id         bigint      not null auto_increment,
    report_id  bigint      not null,
    sampler    varchar(200),
    error_type varchar(128),
    message    varchar(2000),
    count      bigint,
    first_time datetime(6),
    last_time  datetime(6),
    primary key (id),
    key idx_perf_report_error (report_id)
) engine = InnoDB;

-- 执行**报错日志**（逐条失败样本；S-193）：一次执行里**个别失败请求**的行（不是聚合），用于排查
create table if not exists perf_report_log (
    id         bigint      not null auto_increment,
    report_id  bigint      not null,
    -- 相对开始的**毫秒偏移**（执行机有就带上，便于按时间对齐趋势图）
    t          bigint,
    sampler    varchar(200),
    -- ERROR / WARN
    level      varchar(16),
    message    varchar(2000),
    primary key (id),
    key idx_perf_report_log (report_id)
) engine = InnoDB;

-- 时间序列（趋势图用）：按桶的逐时刻曲线数据（`t` = 相对开始的毫秒偏移）
create table if not exists perf_report_series (
    report_id bigint not null,
    t         bigint not null,
    tps       double,
    rt        double,
    users     bigint,
    errors    bigint,
    bucket_ms bigint,
    key idx_perf_report_series (report_id, t)
) engine = InnoDB;

-- 正式测试报告（导出用）：一次执行一份，**重新生成即覆盖**。Markdown 正文存库（短），
-- 导出时前端下载 .md；不走文件存储——报告是派生物，随时可由报告数据重算。
create table if not exists perf_report_doc (
    id           bigint      not null auto_increment,
    execution_id bigint      not null,
    format       varchar(32) not null default 'MARKDOWN',
    content      mediumtext,
    create_time  datetime(6),
    update_time  datetime(6),
    primary key (id),
    unique key uk_perf_report_doc (execution_id)
) engine = InnoDB;

-- 调优报告：一次执行一份，**规则生成**「瓶颈分析 + 调优建议」，重新生成即覆盖。Markdown 正文存库。
create table if not exists perf_tuning_report (
    id           bigint not null auto_increment,
    execution_id bigint not null,
    content      mediumtext,
    create_time  datetime(6),
    update_time  datetime(6),
    primary key (id),
    unique key uk_perf_tuning_report (execution_id)
) engine = InnoDB;

-- 报告模板：按作用域（功能 / 性能 / 安全…）配报告正文模板，生成时的 `{{占位符}}` 会被替换。
-- 生成正式报告时取**该作用域最新一条**；没有则用内置版式。
create table if not exists perf_report_template (
    id          bigint      not null auto_increment,
    name        varchar(200) not null,
    scope       varchar(32)  not null default '性能',
    body        mediumtext,
    format      varchar(32)  not null default 'MARKDOWN',
    create_time datetime(6),
    update_time datetime(6),
    primary key (id)
) engine = InnoDB;

-- JMX 脚本确认表：每场景每项一行，存**人工复核**（自动判定只是提示，复核过则以复核为准）。
create table if not exists perf_script_check (
    id          bigint       not null auto_increment,
    scenario_id bigint       not null,
    item_key    varchar(64)  not null,
    satisfied   tinyint      not null default 0,
    note        varchar(1000),
    reviewer    varchar(64),
    update_time datetime(6),
    primary key (id),
    unique key uk_perf_script_check (scenario_id, item_key)
) engine = InnoDB;

-- ===== 高级配置（场景编辑页「高级配置」页签）=====

-- 超时与响应码：一个场景一行
create table if not exists perf_scenario_advanced (
    id                  bigint      not null auto_increment,
    scenario_id         bigint      not null,
    connect_timeout_ms  int,
    response_timeout_ms int,
    aggregate_sec       int,
    response_codes      varchar(255),
    -- **本场景覆盖引擎的能力集**（S-234 P4 / S-229 ②）：JSON 数组文本（逗号分隔亦可）。
    -- **空 = 继承引擎的默认能力集**（`perf_engine.capabilities`）——
    -- 「平台默认 + 场景覆盖」口径（照 27 册 `perf_survey_field`）。
    -- **为什么需要这一列**：此前高级配置块该显哪些**完全由引擎的 capabilities 一刀切**
    -- ⇒ 管理员改一下引擎的能力集，**所有用它的场景界面都跟着变**；
    -- 而「关系应该是可配置的」意味着**场景自己也能决定**。
    cap_overrides      longtext,
    -- S-108 余·通用块扩展列：commandLine/configFileIds/portMappings 等非标准通用块字段整体 JSON 存取
    -- （通用块机制与列结构解耦——未来新增通用块零 DDL 变更）。
    advanced_extra     longtext,
    update_time         datetime(6),
    primary key (id),
    unique key uk_perf_advanced (scenario_id)
) engine = InnoDB;

-- 场景的**执行日志级别**（JMeter 的 log level）：单独一张扩展表（守「建表只建不改」，不动 advanced 主表）。
-- 默认 ERROR（JMeter 的默认：只记错误）；执行时随任务下发给执行机，落到 JMeter 的根 logger。
create table if not exists perf_scenario_log (
    scenario_id bigint      not null,
    log_level   varchar(16) not null default 'ERROR',
    update_time varchar(32),
    primary key (scenario_id)
) engine = InnoDB;

-- 域名绑定：域名 → IP（写到压力机的 hosts）
create table if not exists perf_domain_binding (
    id           bigint       not null auto_increment,
    scenario_id  bigint       not null,
    domain       varchar(255) not null,
    ip           varchar(64)  not null,
    enabled      tinyint      not null default 1,
    order_index  int          not null default 0,
    primary key (id),
    key idx_perf_domain (scenario_id)
) engine = InnoDB;

-- CSVDataSet：场景里每个参数化文件一行（是否按压力机分割 / 是否含表头 / 是否启用）
create table if not exists perf_csv_dataset (
    id             bigint  not null auto_increment,
    scenario_id    bigint  not null,
    file_id        bigint  not null,
    split          tinyint not null default 0,
    include_header tinyint not null default 0,
    order_index    int     not null default 0,
    primary key (id),
    unique key uk_perf_csv_dataset (scenario_id, file_id)
) engine = InnoDB;

-- 变量：kind = ENV（自定义变量）/ JMETER（JMeter Properties）/ SYSTEM（System Properties）
create table if not exists perf_variable (
    id           bigint       not null auto_increment,
    scenario_id  bigint       not null,
    kind         varchar(16)  not null default 'ENV',
    name         varchar(255) not null,
    `value`      varchar(2000),   -- H2 保留字：反引号包裹（MySQL/H2 双方言合法）
    enabled      tinyint      not null default 1,
    order_index  int          not null default 0,
    primary key (id),
    key idx_perf_variable (scenario_id, kind)
) engine = InnoDB;

-- 监控拓扑（S-198）：把被测系统按**层级**组织——系统 → 模块 → 子模块 → … → 主机，**任意深度**。
-- 自引用树；`parent_id` 空 = 顶层（系统）节点；`kind` = 层级标签（**自由文本**，常用「系统/模块/子模块/主机」，
-- 但平台**不钉死层数**）。采集端点列（ip/port/method/…）只在**叶子（主机）**有意义。
-- 供场景按**节点 id** 绑定（`perf_plan_group.monitor_node_id`）——绑到任一节点即采该节点**子树**的全部主机。
-- 取代旧的扁平 `perf_monitor` / `perf_monitor_group(+member)` / 按场景 `perf_monitor_node`（均已删）。
create table if not exists perf_monitor_topology (
    id          bigint       not null auto_increment,
    project_id  bigint       not null,
    work_type   varchar(32)  not null,
    parent_id   bigint,
    kind        varchar(32)  not null default 'MODULE',
    name        varchar(255) not null,
    description varchar(500),
    order_index int          not null default 0,
    ip          varchar(64),
    port        int,
    method      varchar(32),
    metric_url  varchar(500),
    log_path    varchar(500),
    last_probe  datetime(6),
    create_time datetime(6),
    update_time datetime(6),
    primary key (id),
    key idx_perf_monitor_topo_scope (project_id, work_type, parent_id),
    key idx_perf_monitor_topo_parent (parent_id),
    -- 节点名**同父节点下唯一**（S-173）：parent_id 可空，唯一索引不约束 NULL，顶层同名由处理器兜。
    unique key uk_perf_monitor_topology_name (project_id, work_type, parent_id, name)
) engine = InnoDB;

-- 场景文件的**启用状态**（文件对话框里勾选"参与本次压测"）：一个文件一行，缺省视为启用
create table if not exists perf_file_state (
    id      bigint  not null auto_increment,
    file_id bigint  not null,
    enabled tinyint not null default 1,
    primary key (id),
    unique key uk_perf_file_state (file_id)
) engine = InnoDB;


-- 执行记录的**结论**：人给这次压测下的判断（待定 / 通过 / 不通过 / 忽略）+ 备注。
-- 一条执行一行，缺省即「待定」。状态来自压测结果，结论来自人的判断——两者不要混。
create table if not exists perf_execution_conclusion (
    id           bigint       not null auto_increment,
    execution_id bigint       not null,
    state        varchar(16)  not null default 'PENDING',
    note         varchar(500),
    operator     varchar(64),
    update_time  datetime(6),
    primary key (id),
    unique key uk_perf_execution_conclusion (execution_id)
) engine = InnoDB;

-- 执行的**迭代归属**（需求 29-7）：一次执行可归入某项目迭代，便于「按迭代看」。扩展表（守建表只建不改）。
create table if not exists perf_execution_iteration (
    execution_id bigint      not null,
    iteration_id bigint      not null,
    update_time  datetime(6),
    primary key (execution_id)
) engine = InnoDB;


-- 执行记录的**领取与实时进度**（执行机池化）：一条执行一行，谁领走、何时领、跑到哪了。
-- 不给 perf_execution 加列（建表脚本只建不改），领取关系与进度放这张扩展表。
create table if not exists perf_execution_node (
    id            bigint      not null auto_increment,
    execution_id  bigint      not null,
    node_id       bigint      not null,
    claimed_time  datetime(6),
    progress_pct  int,
    progress_json text,
    updated       datetime(6),
    primary key (id),
    unique key uk_perf_execution_node (execution_id),
    key idx_perf_execution_node_node (node_id)
) engine = InnoDB;

-- 线程组压力配置的扩展字段（step / RPS / 分配策略）：**扩展表**——不改 perf_group_pressure
create table if not exists perf_group_pressure_ext (
    scenario_id    bigint      not null,
    group_name     varchar(128) not null,
    step_sec       int,
    rps_enabled    tinyint     not null default 0,
    rps_limit      int,
    alloc_strategy varchar(32),
    primary key (scenario_id, group_name)
) engine = InnoDB;
-- 场景级运行配置（资源池 / 自动停止 / 延迟时间）：**扩展表**
create table if not exists perf_scenario_run_ext (
    scenario_id bigint  not null,
    pool        varchar(128),
    auto_stop   tinyint not null default 0,
    delay_sec   int,
    primary key (scenario_id)
) engine = InnoDB;

-- ── 执行机**资源池**（P5/S-215 池合并）：池的结构资产已并入 ops 域
-- （ops_pool / ops_pool_node / ops_pool_sched，含成员空间 node_kind 与 PERF 调度语义），
-- perf 只读（消费方按 key 读属主表）；本域只留**调度运行态**：轮询游标与场景 → 池引用。
-- 池的**轮询游标**（V2-7）：ROUND_ROBIN 策略记「上次派给了谁」，下次派给它的下一个 ONLINE 成员（扩展表）。
create table if not exists perf_pool_cursor (
    pool_id      bigint      not null,
    last_node_id bigint      not null,
    update_time  varchar(32),
    primary key (pool_id)
) engine = InnoDB;

-- **场景 → 池**的引用（扩展表）：`perf_scenario_run_ext.pool` 那列是自由文本，保留作兼容，
-- 新数据走这张表（按 pool_id 精确引用，池改名 / 改模式都跟着走）
create table if not exists perf_scenario_pool_ref (
    scenario_id bigint not null,
    pool_id     bigint not null,
    primary key (scenario_id)
) engine = InnoDB;

-- **结果输出（自定义 JMeter 后端监听器）**：一个场景一行——把压测样本实时写到外部数据源
-- （MySQL / MQ / InfluxDB），**目标表结构可配置**（`columns_spec` = 逻辑字段→目标列 的映射）。
-- 执行时随任务下发给执行机（见 `docs/03_业务模块/压测执行机.md` §结果输出）；默认关闭。
create table if not exists perf_scenario_result_sink (
    scenario_id  bigint       not null,
    enabled      tinyint      not null default 0,
    -- MYSQL / INFLUXDB / MQ
    sink_type    varchar(16)  not null default 'MYSQL',
    -- MySQL: jdbc URL；InfluxDB: HTTP 基址；MQ: HTTP 地址
    endpoint     varchar(512),
    -- InfluxDB: 库名；MQ: topic；MySQL 用不到
    target       varchar(255),
    username     varchar(128),
    -- 口令 / token（接口回显脱敏；生产建议改用环境变量下发）
    secret       varchar(512),
    -- 目标表 / measurement
    table_name   varchar(128),
    -- 字段映射：逻辑名:目标名,...（见 SchemaMapping）
    columns_spec varchar(1024),
    batch_size   int          not null default 100,
    update_time  datetime(6),
    primary key (scenario_id)
) engine = InnoDB;

-- **执行引擎版本选择**：一个场景一行——指定 JMeter / JDK 的**安装目录名**（执行机 baseDir 下的一级子目录名）。
-- 指定了就走**外部进程**引擎（可更换 JMeter 与 JDK 版本，见 `压测执行机.md` §执行引擎）；
-- 留空则用执行机默认（内嵌或外部，看执行机配置）。
--
-- **S-222 补两列 pack 引用**：`jmeter_version` / `jdk_version` 此前是**自由文本**——
-- 与 `perf_engine_pack.version` **零关联**（无外键、无校验、无 join），
-- 用户填个不存在的版本名，平台不报错，一路传到执行机才炸「版本目录不存在」。
-- 故加 `*_pack_id` 两列指向已登记的安装包；**version 两列保留**——
-- 它们是「版本目录名」的**物化值**，`ExecutionClaim` 下发的 `{jmeter,jdk}` 要的就是目录名，
-- 保留它 ⇒ **claim 与 agent 一行不改**。
create table if not exists perf_scenario_engine (
    scenario_id    bigint      not null,
    jmeter_version varchar(128),
    jdk_version    varchar(128),
    -- S-222：选了哪个已登记的安装包（空 = 自由填目录名）
    jmeter_pack_id bigint,
    jdk_pack_id    bigint,
    update_time    datetime(6),
    primary key (scenario_id)
) engine = InnoDB;

-- ===== 压测引擎清单（平台级，S-222）=====
-- **引擎类型**（jmeter / k6 / gatling / locust / 自定义）：跑脚本用**哪种**压测工具。
--
-- **为什么数据化成表**（此前是 `sys_config` 的 `perf.engines` 一串文本）：
-- 用户要「一个页面可以自定义添加引擎」——配置键只能改文本，**不能增删改**、
-- 不能带元数据（说明 / 图标 / 排序）、也不能被外键引用。
-- `perf.engines` 配置键**降级为幂等种子**（表里没有内置四引擎时按它补种），
-- 真源是这张表。
--
-- **与 `perf_engine_pack` 的分工**：`perf_engine` 是**类型**（jmeter），
-- `perf_engine_pack` 是**它的某个版本包**（jmeter 5.6.3）——一个引擎多个包。
create table if not exists perf_engine (
    id            bigint       not null auto_increment,
    -- 引擎 id（jmeter/k6/…）：**稳定键**，外部引用用（不随显示名变）
    code          varchar(32)  not null,
    name          varchar(64)  not null,
    -- 脚本格式（jmx / k6 / js / …）：决定编辑器按什么分发（元件树 vs 代码编辑器）
    script_format varchar(32)  not null,
    -- Monaco 的 language
    language      varchar(32)  not null default 'plaintext',
    -- 脚本文件扩展名
    extension     varchar(16)  not null default 'txt',
    -- 该引擎对「测试单元」的自称（S-106：JMeter=线程组、k6=executor…；空=通用「测试单元」）
    unit_name   varchar(32)  NULL,
    -- 高级配置能力集（逗号分隔；S-108 口径：前端按它显隐各块，不写死 scriptFormat）
    capabilities  varchar(255),
    description   varchar(512),
    -- 1 = 内置引擎：可改不可删（同设备类型的口径）
    builtin       tinyint      not null default 0,
    sort_order    int          not null default 0,
    create_time   varchar(32),
    update_time   varchar(32),
    is_deleted    tinyint      not null default 0,
    primary key (id),
    unique key uk_perf_engine_code (code, is_deleted)
) engine = InnoDB;

-- ===== 执行引擎安装包（平台级）=====
-- JMeter / JDK 的**官方发布压缩包**：平台收下 → 从包内顶级目录识别版本名 → 登记；执行机按需拉取解包。
-- **平台级**（不带 project_id / work_type）：这俩是执行机的基础设施，与项目无关——与 global-pools 同理。
--
-- **S-222：`kind` 废掉，改 `engine_code`**：「JMeter / JDK」不是两个**引擎**——
-- **JMeter 是一个引擎，JDK 是它的运行时依赖**（agent 侧本来就是两个 base dir：
-- jmeterBaseDir / jdkBaseDir）。故「这个包属于哪个引擎」由 `engine_code` 表达，
-- 唯一键随之从 `(kind, version)` 改为 `(engine_code, version)`。
create table if not exists perf_engine_pack (
    id          bigint       not null auto_increment,
    -- 所属引擎（S-222）：→ perf_engine.code。一个引擎可有多个版本包。
    engine_code varchar(32)  not null,
    version     varchar(128) not null,
    filename    varchar(255) not null,
    -- **字节与令牌都在内核制品库**（S-166）：这里只留引用 + 引擎语义（engine_code/version）。
    -- 收敛前 perf 自己存一份字节、自己发令牌、自己一个匿名端点——同一件事两处描述。
    artifact_id bigint       not null,
    store_key   varchar(255) not null,
    size_bytes  bigint       not null default 0,
    sha256      varchar(64),
    uploader    varchar(64),
    download_token varchar(64),
    create_time datetime(6),
    primary key (id),
    unique key uk_perf_engine_pack_engine_version (engine_code, version),
    key idx_perf_engine_pack_artifact (artifact_id),
    key idx_perf_engine_pack_token (download_token)
) engine = InnoDB;


-- ============================================================
-- S-306 引擎管理通用化（39 册）：引擎**本体注册**（engine_registry）与**安装包**（engine_pack）
-- ——**域无关**（domain_code：PERF/MOCK/…），接替 perf_engine / perf_engine_pack 的本体角色。
-- 旧两表保留为迁移期快照（建表只建不改）；下方回填幂等、保 id。
-- ============================================================
create table if not exists engine_registry (
    id            bigint       not null auto_increment,
    -- 所属域（39 册 §二：开放词汇，对齐 33 册 deploy_component.domain_code）
    domain_code   varchar(16)  not null default 'PERF',
    -- 引擎 id（jmeter/k6/…）：**域内稳定键**，外部引用用（不随显示名变）
    code          varchar(64)  not null,
    name          varchar(128) not null,
    -- 引擎形态（39 册 §二：jmeter / k6 / script-runtime / … 引擎自声明，开放；回填=code）
    kind          varchar(32)  not null default '',
    -- 脚本格式 / Monaco 语言 / 扩展名（沿用 perf_engine 既有列语义）
    script_format varchar(32),
    language      varchar(32),
    extension     varchar(16),
    unit_name     varchar(64),
    capabilities  varchar(255) not null default '',
    description   varchar(512),
    builtin       tinyint      not null default 0,
    -- 包版本识别规则 JSON（39 册 §四：archive / versionFrom / versionRegex；空 = 通用识别）
    pack_detect   text,
    sort_order    int          not null default 0,
    create_time   varchar(32),
    update_time   varchar(32),
    is_deleted    tinyint      not null default 0,
    primary key (id),
    -- 软删先例同 perf_engine：唯一键含 is_deleted（软删行不占键，S-40/S-164 教训；39 册 §十 评审补遗）
    unique key uk_engine_registry_code (domain_code, code, is_deleted)
) engine = InnoDB;

create table if not exists engine_pack (
    id          bigint       not null auto_increment,
    -- 所属域：包随其引擎走（engine_registry.domain_code）
    domain_code varchar(16)  not null default 'PERF',
    engine_code varchar(64)  not null,
    version     varchar(128) not null,
    filename    varchar(255) not null,
    artifact_id bigint       not null,
    store_key   varchar(255) not null,
    size_bytes  bigint       not null default 0,
    sha256      varchar(64),
    -- 39 册 §十一（对标 Jenkins/Temurin 按平台分发）：空 = 通用包；件⑤ claim 按节点平台匹配
    os          varchar(16)  not null default '',
    arch        varchar(16)  not null default '',
    uploader    varchar(64),
    download_token varchar(64),
    create_time datetime(6),
    update_time datetime(6),
    primary key (id),
    unique key uk_engine_pack_version (domain_code, engine_code, version),
    key idx_engine_pack_artifact (artifact_id),
    key idx_engine_pack_token (download_token)
) engine = InnoDB;

-- 数据回填（幂等：已有同键行即跳过；**保 id**——perf_scenario_engine.*_pack_id 与
-- artifact.usage 按 id 引用，回填不得断链）。pack_detect 种子：jmeter / jdk 的 topdir
-- 现行为（39 册 §四：versionFrom=topdir＝「从包内顶级目录名取」）。
insert into engine_registry (id, domain_code, code, name, kind, script_format, language, extension,
                             unit_name, capabilities, description, builtin, pack_detect, sort_order,
                             is_deleted, create_time, update_time)
select e.id, 'PERF', e.code, e.name, e.code, e.script_format, e.language, e.extension,
       e.unit_name, coalesce(e.capabilities, ''), e.description, e.builtin,
       case e.code when 'jmeter' then '{"archive":"zip|tar.gz","versionFrom":"topdir"}'
                   when 'jdk' then '{"archive":"zip|tar.gz","versionFrom":"topdir"}' end,
       e.sort_order, e.is_deleted, e.create_time, e.update_time
from perf_engine e
where not exists (
    select 1 from engine_registry r
    where r.domain_code = 'PERF' and r.code = e.code and r.is_deleted = e.is_deleted
);

insert into engine_pack (id, domain_code, engine_code, version, filename, artifact_id, store_key,
                         size_bytes, sha256, os, arch, uploader, download_token, create_time, update_time)
select p.id, 'PERF', p.engine_code, p.version, p.filename, p.artifact_id, p.store_key,
       p.size_bytes, p.sha256, '', '', p.uploader, p.download_token, p.create_time, null
from perf_engine_pack p
where not exists (
    select 1 from engine_pack q
    where q.domain_code = 'PERF' and q.engine_code = p.engine_code and q.version = p.version
);
-- ============================================================
-- S-109 需求调研表（27 册 §3.3）：调研项注册表——「项可配、提示可配」落点。
-- 平台默认项 project_id=0；项目覆盖项带本项目 id——取「项目 ∪ 平台」并按 key 覆盖。
-- ============================================================
create table if not exists perf_survey_field (
    id          bigint       not null auto_increment,
    project_id  bigint       not null default 0,
    field_key   varchar(64)  not null,
    label       varchar(128) not null,
    section     varchar(64)  not null default '',
    type        varchar(16)  not null default 'text',
    options_json text,
    hint        varchar(255),
    placeholder varchar(255),
    required    tinyint      not null default 0,
    order_index int          not null default 0,
    enabled     tinyint      not null default 1,
    is_deleted  tinyint      not null default 0,
    create_time datetime(6),
    update_time datetime(6),
    primary key (id),
    key idx_perf_survey_field_scope (project_id, field_key)
) engine = InnoDB;

-- S-109（27 册 §3.1）：调研表头（项目维度资产）。
create table if not exists perf_survey (
    id            bigint       not null auto_increment,
    project_id    bigint       not null,
    work_type     varchar(32)  not null default 'performance',
    name          varchar(255) not null,
    target_system varchar(255),
    status        varchar(16)  not null default 'DRAFT',
    origin        varchar(16)  not null default 'MANUAL',
    source_docs   text,
    is_deleted    tinyint      not null default 0,
    create_time   datetime(6),
    update_time   datetime(6),
    primary key (id),
    key idx_perf_survey_project (project_id, is_deleted)
) engine = InnoDB;

-- S-109（27 册 §3.2）：逐项取值——产物实体（field_key 不加外键，项删值仍在同 S-100）。
create table if not exists perf_survey_item (
    id          bigint      not null auto_increment,
    survey_id   bigint      not null,
    field_key   varchar(64) not null,
    value_text  text,
    origin      varchar(16) not null default 'MANUAL',
    origin_ref  varchar(255),
    confirmed   tinyint     not null default 0,
    is_deleted  tinyint     not null default 0,
    create_time datetime(6),
    update_time datetime(6),
    primary key (id),
    key idx_perf_survey_item_survey (survey_id, field_key)
) engine = InnoDB;

-- S-109（27 册 §3.4）：文档解析规则——定位块→取值→简单后处理三段式，不执行任意脚本。
create table if not exists perf_survey_rule (
    id               bigint       not null auto_increment,
    project_id       bigint       not null default 0,
    name             varchar(128) not null,
    match_kind       varchar(16)  not null,
    match_expr       text,
    target_field_key varchar(64)  not null,
    extract          varchar(32),
    transform        varchar(255),
    order_index      int          not null default 0,
    enabled          tinyint      not null default 1,
    is_deleted       tinyint      not null default 0,
    create_time      datetime(6),
    update_time      datetime(6),
    primary key (id),
    key idx_perf_survey_rule_scope (project_id, enabled)
) engine = InnoDB;

-- ============================================================
-- S-273 引擎组件化·域泛化（33 册 §二+§九）：部署组件模板清单——**域无关**
-- （domain_code=PERF/MOCK/...；unit_code=引擎/挡板运行时），组件关系（requires）
-- 驱动部署方案推导；挡板/制品/资源池关系配置与性能引擎同页同构（用户 2026-11-13 定向）。
-- ============================================================
create table if not exists deploy_component (
    id           bigint       not null auto_increment,
    engine_code  varchar(64)  not null,
    role_code    varchar(64)  not null,
    role_name    varchar(128) not null,
    is_execution tinyint      not null default 0,
    deploy_kind  varchar(16)  not null default 'process',
    requires     varchar(255) not null default '',
    pack_refs    varchar(255) not null default '',
    defaults_json text,
    capabilities varchar(255) not null default '',
    is_deleted   tinyint      not null default 0,
    primary key (id),
    unique key uk_engine_component (engine_code, role_code)
) engine = InnoDB;

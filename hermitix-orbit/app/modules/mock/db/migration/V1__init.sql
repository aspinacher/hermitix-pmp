-- 挡板工具（mock，S-92 重构）：**disguiser 挡板的管理台 + 配置台**的数据。
-- 运行时是外部项目 disguiser（gitee.com/aspinacher/disguiser）——本插件不模拟任何流量，
-- 只管：实例台账（哪台机器跑着哪个挡板）+ 交易配置（方法+路径→响应）+ 打包下发。
--
-- 台账：一个实例 = 一台机器（ops_node）上跑的一个 disguiser 进程（交易口 http_port，默认 11000）。
-- **部署目标必须是独立环境**（S-94）：平台管理的实例 node_id 必填且须是 REMOTE 机器（禁平台本机）；
-- 部署形态 deploy_form = CONTAINER（docker run）/ VM（进程式，lab 用容器模拟虚机）；
-- 机器可归「环境池」（mock_env_pool）以池化管理。挂被测系统（system_code，空=平台级通用）与项目（project_id）。
-- external=1 的行是**外部已有**的挡板（平台只登记不部署），与平台管的实例同一张台账——不另立第二张登记表。

-- ============ 挡板运行时（S-234 P3）============
--
-- **「挡板实现」此前完全不存在于数据模型里**：disguiser 的协议常量（`--mode=httpServer` /
-- `11000` / `scripts/httpServer` / `disguise.out` / `mock-{port}` / `hermitix-orbit-agent`）
-- 全部**固化在 ops 插件的 Java 常量里**（`OpsActionHandler.seedBuiltinActions`），
-- 打包格式与 IDE 虚拟文件名则固化在 mock 插件的代码里（`MockTxnPackage` / `ideTypes`）。
-- ⇒ 「换一种挡板实现」要**改两个插件的代码**，且两边对协议的认知必须手工对齐。
--
-- **这张表就是那个「实现」的显式维度**（S-182 提了很久、一直缺的就是它）：
-- 一行 = 一种挡板实现。**它不放实现内部的文件结构**（那些是命令模板与打包器的事），
-- 只放**平台需要知道、且换个实现就会不同**的东西。
--
-- **为什么参数默认值放这里**（`param_defaults`）：实现专属的启动参数（`--mode=httpServer`、
-- 容器内端口、热加载目录…）**是实现的属性**，不是动作的属性——同一个实现的所有动作
-- 都要用同一份。放成 JSON ⇒ 加一种实现**不必改表结构**（照 `perf_engine.capabilities` 的做法）。
create table if not exists mock_runtime (
    id           bigint       not null auto_increment,
    -- **稳定键**（S-234 P2 的口径）：外部引用用它，不随显示名变。
    code         varchar(64)  not null,
    name         varchar(128) not null,
    -- **部署形态**（怎么装）：CONTAINER（容器）/ VM（虚机，进程式）。
    -- ⚠️ 这是**正交于实现**的一维：同一个实现两种形态都能装（disguiser 就是）。
    deploy_form  varchar(16)  not null default 'CONTAINER',
    -- **运行时包的形态**：jar（单文件）/ archive（压缩包）/ image（只用镜像）。
    -- 决定制品库里的分类与扩展名校验。
    package_kind varchar(16)  not null default 'jar',
    -- **制品库分类**（运行时包归哪一类）：照 `artifact_category.code`。
    artifact_category varchar(32),
    -- **脚本语言**（groovy / lua …）：决定合规检查用哪套规则、IDE 用什么语法高亮。
    script_language varchar(16) not null default 'groovy',
    -- **IDE 虚拟文件集**：JSON 数组 [{name, kind, language}]。
    -- kind: meta（声明文件）/ script（脚本文件）。
    -- 此前写死在 `ideTypes.ts`（main.groovy / transaction.yaml）——换个实现就得改代码。
    files        longtext,
    -- **参数默认值**：JSON 对象 {参数名: 默认值}。
    -- 实现专属的启动参数放这里（--mode / 容器内端口 / 热加载目录 / 日志文件 / 容器名前缀 …），
    -- 动作模板里用占位符，缺参时由这里兜底。
    param_defaults longtext,
    -- **默认端口**（实例表单的缺省）：11000 等。
    port_default int,
    -- **容器基础镜像**（含 JRE 等运行时）：docker run 形态用。
    container_image varchar(255),
    -- **容器内端口**（宿主机端口 → 容器内端口的映射目标）。
    container_port int,
    -- 1 = 内置实现（可改不可删）。
    builtin      tinyint      not null default 0,
    description  varchar(512),
    create_time  varchar(32),
    update_time  varchar(32),
    is_deleted   tinyint      not null default 0,
    primary key (id),
    -- 稳定键唯一（含 is_deleted：软删行不占键，同 S-173/S-40 口径）
    unique key uk_mock_runtime_code (code, is_deleted)
) engine = innodb default charset = utf8mb4;

create table if not exists mock_instance (
    id           bigint       not null auto_increment,
    name         varchar(128) not null,
    -- 归属被测系统（sys_system.code；空 = 通用实例，不属于任何系统）
    system_code  varchar(64),
    -- 归属项目（sys_project.id；空 = 平台级）
    project_id   bigint,
    -- 跑在哪台机器（ops_node.id；空 = LOCAL（平台本机）/外部登记）
    node_id      bigint,
    -- disguiser 交易口（httpServer 模式；容器实测默认 11000）
    http_port    int          not null default 11000,
    -- 实例工作目录（disguiser.jar 与 scripts/httpServer/ 所在；部署与下发都往这里写）
    work_dir     varchar(255),
    -- 绑定的 disguiser 制品（artifact.id，制品库插件；外部登记为空）
    deploy_artifact_id bigint,
    -- 部署形态（S-94）：CONTAINER = 目标机 docker run；VM = 目标机进程式（java -jar）。lab 用容器模拟虚机
    deploy_form  varchar(16)  not null default 'CONTAINER',
    -- **运行时实现**（S-234 P3）：空 = 未指定（回落内置默认 disguiser）。
    -- 指 `mock_runtime.code`（**按 code 引用，不按 id**——id 会随库重建变）。
    runtime_code varchar(64),
    -- **实例级 meta 文件真源**（S-182 P1，40 册 §3.3）：OpenResty 的 nginx.conf 是**实例级**文件
    -- （一实例一份），与交易级 meta（transaction.yaml，真源在 mock_rule 列）不同层——落这里。
    -- null = 未编辑（打包取它，空则 1001 拒绝打包）。
    conf_body    longtext,
    -- 部署环境池（mock_env_pool.id；空 = 未挂池、直接指定 node_id）
    pool_id      bigint,
    -- 1 = 外部已有的挡板（只登记地址，平台不负责部署/启停/下发）
    `external`   tinyint      not null default 0,
    -- UNKNOWN / RUNNING / STOPPED——由状态探测或部署/停止动作的结果更新
    status       varchar(16)  not null default 'UNKNOWN',
    -- **交易线的时间戳**（S-221）：最后一次打包 / 最后一次下发。
    -- **为什么要有**：此前**完全没有**——下发完不知道目标机上跑的是哪版规则，
    -- 用户只能反复重发。「说不清下发干嘛」在运维上的真实后果就是这条信息缺失。
    last_pack_time     varchar(32),
    last_dispatch_time varchar(32),
    description  varchar(512),
    create_time  varchar(32),
    update_time  varchar(32),
    is_deleted   tinyint      not null default 0,
    primary key (id),
    key idx_mock_instance_scope (system_code, project_id),
    -- 实例名**项目内唯一**（S-173，语义见 sqlite 同名索引的注释）：含 is_deleted 让软删行不占键，
    -- 软删时另把 name 改写成 `name#deleted#<id>` 主动释放键（守 S-40/S-164）。
    unique key uk_mock_instance_name (project_id, name, is_deleted)
) engine = InnoDB;

-- 挡板交易规则：一条 = 实例交易口上的一个「方法+路径 → 响应」映射（打包进 zip 由 disguiser 执行）。
-- S-92 重构期口径：旧 mock_service / mock_api / mock_api_ext 一并废弃（表删）；
-- 本表承袭旧 mock_rule 的名字与语义并扩列——一表承载，不拆 ext（S-91①）。
create table if not exists mock_rule (
    id           bigint       not null auto_increment,
    instance_id  bigint       not null,
    name         varchar(128),
    -- HTTP 方法；ANY = 匹配全部方法
    method       varchar(16)  not null default 'ANY',
    path         varchar(512) not null,
    resp_status  int          not null default 200,
    -- 响应头 JSON 数组 [{name, value}]（空 = 只带 Content-Type）
    resp_headers text,
    resp_body    longtext,
    delay_ms     int          not null default 0,
    enabled      tinyint      not null default 1,
    -- 同实例内多条命中时按 order_index 取第一条
    order_index  int          not null default 0,
    -- 0 = 配置版（上面的三板斧生成模板）；1 = 脚本版（script_body 原样进 main.groovy，S-93）
    script_mode  tinyint      not null default 0,
    -- 脚本版全文：execute(request, response) 契约（声明与实现分离——method/path 仍从上面列取）
    script_body  longtext,
    create_time  varchar(32),
    update_time  varchar(32),
    is_deleted   tinyint      not null default 0,
    primary key (id),
    key idx_mock_rule_instance (instance_id, enabled, order_index)
) engine = InnoDB;

-- 挡板**部署环境池**（S-94）：一组可供挡板部署的机器——部署挡板不再随手挑节点，而是从池里分配。
-- 平台级（不挂项目：挡板实例常是多项目共享的「关联系统」模拟）；与 perf_pool「同形不同域」（分表，不互读）。
create table if not exists mock_env_pool (
    id           bigint       not null auto_increment,
    name         varchar(128) not null,
    -- 池的部署形态：CONTAINER（目标机 docker run）/ VM（目标机进程式 java -jar）
    `form`       varchar(16)  not null default 'CONTAINER',
    description  varchar(512),
    create_time  varchar(32),
    update_time  varchar(32),
    primary key (id),
    unique key uk_mock_env_pool_name (name)
) engine = InnoDB;

-- 池成员：池 → 机器（ops_node.id）。一台机器可属多池。
create table if not exists mock_env_pool_node (
    pool_id bigint not null,
    node_id bigint not null,
    primary key (pool_id, node_id)
) engine = InnoDB;

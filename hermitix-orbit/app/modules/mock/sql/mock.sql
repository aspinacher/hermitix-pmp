-- 挡板插件 SQL 目录（S-92 重构）：实例台账（mock_instance）+ 交易配置（mock_rule）。
-- 运行时是外部 disguiser；本目录只服务「管理 + 配置」：CRUD、状态更新、按实例打包。
-- 旧 mock.service.* / mock.api.* / mock.api.ext.* 随旧三表一并废弃（重构期不留兼容）。

-- name: mock.instance.list
-- 挡板列表（S-225）：**带规则数**——「哪些挡板还空着」要一眼可见。
--
-- 规则数用**聚合子查询**（不是 left join + group by）：join + group by 要额外处理
-- 「没有规则的实例」（left join 出来是 null 行）；子查询写法在两方言（SQLite / MySQL）上
-- 行为一致，且**不改变主查询的行数**（一个实例对应恰好一行）——
-- 分页的 count 与 list 才不会对不上。
--
-- **片段类语句**（以空格开头 / 结尾）与基础语句拼接使用，**前导 / 尾随空格是语义的一部分**。
--
-- ⚠️ **本条不含 where**——where 由 `listWhere` + 若干筛选片段拼成（见下）。
-- 早先写成「基础语句自带 where + 又拼一段」⇒ 拼出 `...is_deleted = 0where ...` ⇒
-- **SQLite 直接报 unrecognized token**（实测踩到，2026-11-09）。
--
-- ⚠️ **末尾的空格是语义的一部分**：片段靠它与本条隔开——
-- `from mock_instance i` + `where ...` 会拼成 `from mock_instance iwhere ...`
-- （又是一个 unrecognized token）。照 audit 的写法：**基础语句以空格结尾，where 片段不加前导空格**。
select i.id, i.name, i.system_code as "systemCode", i.project_id as "projectId", i.node_id as "nodeId", i.http_port as "httpPort", i.work_dir as "workDir", i.deploy_artifact_id as "deployArtifactId", i.deploy_form as "deployForm", i.runtime_code as "runtimeCode", i.pool_id as "poolId", i.`external`, i.status, i.last_pack_time as "lastPackTime", i.last_dispatch_time as "lastDispatchTime", i.description, i.update_time as "updateTime", (select count(1) from mock_rule r where r.instance_id = i.id and r.is_deleted = 0) as "ruleCount" from mock_instance i
-- name: mock.instance.listWhere
-- 筛选的**公共 where**（片段按需追加；后面的片段都以空格开头）
where i.is_deleted = 0
-- name: mock.instance.listWhereKeyword
-- 关键词：名称 / 归属系统 / 描述 三路匹配（同 S-48 的多路口径）。
--
-- **端口不放进 like**：整数列 like 字符串要靠隐式类型转换，
-- 而 `cast(... as char)` 在 SQLite 与 MySQL 上**语法不同**（MySQL 要 `char`，SQLite 也认但
-- 行为不同）——**跨方言的雷**。端口改为**独立的一个等值条件**（见 listWherePort）：
-- 用户输入端口时前端传**数字**即可，两方言都安全。
 and (i.name like ? or i.system_code like ? or i.description like ?)
-- name: mock.instance.listWherePort
-- 端口**等值**匹配（不用 like、不用 cast）：整数列直接 `=` 比，两方言都安全
 and i.http_port = ?
-- name: mock.instance.listWhereSystem
 and i.system_code = ?
-- name: mock.instance.listWhereStatus
 and i.status = ?
-- name: mock.instance.listOrder
-- 排序：**白名单**——绝不把用户原文拼进 order by（SQL 注入面）。改排序要改这里。
 order by i.id desc
-- name: mock.instance.listCount
-- 分页总数：与 list 同筛选条件（否则总数与列表对不上——「共 N 条」是假的）。
-- ⚠️ **本条也不含 where**——与 list 一样由片段拼（同上）。
select count(1) as c from mock_instance i
-- name: mock.instance.get
select i.id, i.name, i.system_code as "systemCode", i.project_id as "projectId", i.node_id as "nodeId", i.http_port as "httpPort", i.work_dir as "workDir", i.deploy_artifact_id as "deployArtifactId", i.deploy_form as "deployForm", i.runtime_code as "runtimeCode", i.pool_id as "poolId", i.`external`, i.status, i.last_pack_time as "lastPackTime", i.last_dispatch_time as "lastDispatchTime", i.description, i.update_time as "updateTime", i.conf_body as "confBody" from mock_instance i where i.id = ? and i.is_deleted = 0
-- name: mock.instance.exists
select id from mock_instance where id = ? and is_deleted = 0
-- 记「最后打包 / 最后下发」的时间（S-221）：此前**完全没有**这两个时间，
-- 下发完不知道目标机上跑的是哪版规则 → 用户只能反复重发。
-- **两条分开**：打包是纯计算（在本机生成 zip），下发放到了目标机——是两件事。
-- name: mock.instance.markPacked
update mock_instance set last_pack_time = ? where id = ? and is_deleted = 0
-- name: mock.instance.markDispatched
update mock_instance set last_dispatch_time = ? where id = ? and is_deleted = 0
-- 按名查重（S-173）：同项目内是否已有同名实例（未删的）。excludeId 给编辑时排除自己（0 = 不排除）。
-- project_id 可为空（平台级实例）——空在 SQL 里要 `is null` 比，不能 `= ?`（MySQL 的 NULL 不比任何值）。
-- name: mock.instance.countName
select count(1) as c from mock_instance
 where is_deleted = 0 and name = ? and id <> ?
   and ((project_id is null and ? is null) or project_id = ?)
-- name: mock.instance.insert
-- **16 列 / 14 个 ?**（S-234 P3 加了 runtime_code ⇒ +1；**status 与 is_deleted 是字面量**
-- `'UNKNOWN'` / `0`，不占参数位）。
-- 占位符数必须逐条核：漏改会报 No value specified for parameter N（容器 MySQL 报、
-- 单测 SQLite 不报，整块白掉而单测全绿）——**列序也要核**（参数是按位置传的）。
insert into mock_instance (name, system_code, project_id, node_id, http_port, work_dir, deploy_artifact_id, deploy_form, runtime_code, pool_id, `external`, status, description, create_time, update_time, is_deleted) values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 'UNKNOWN', ?, ?, ?, 0)
-- name: mock.instance.update
update mock_instance set name = ?, system_code = ?, project_id = ?, node_id = ?, http_port = ?, work_dir = ?, deploy_artifact_id = ?, deploy_form = ?, runtime_code = ?, pool_id = ?, `external` = ?, description = ?, update_time = ? where id = ? and is_deleted = 0
-- name: mock.instance.delete
-- 软删**同时把 name 改写**释放唯一键（S-173 + S-40/S-164）：唯一键含 is_deleted 已让软删行不占键，
-- 但 MySQL 的 project_id 可为 NULL——**NULL 不参与唯一判断**，于是两条「平台级同名软删行」
-- 仍会撞 1007。改写 name 让键位彻底空出来，「删过的名能再用」。
-- 用 concat 不用 `||`：MySQL 里 `||` 是逻辑或（会强制转 DOUBLE 报 Data truncation）。
update mock_instance set is_deleted = 1,
      name = concat(name, '#deleted#', id),
      update_time = ? where id = ? and is_deleted = 0
-- name: mock.instance.setStatus
update mock_instance set status = ?, update_time = ? where id = ? and is_deleted = 0
-- name: mock.instance.conf.save
-- 实例级 conf（nginx.conf）**只写小口**（S-182 P1，40 册 §3.3）：conf_body 独立小口进出，
-- 实例 insert/update **不带**该列——防「实例表单整体保存误清 conf」。
update mock_instance set conf_body = ?, update_time = ? where id = ? and is_deleted = 0
-- name: mock.instance.scriptLanguage
-- 实例**生效的脚本语言**（S-182 P1 闸门分发，40 册 §八）：保存/打包双闸按它给检查器传语言——
-- 此前两处写死 groovy，lua 脚本会被契约规则误拦。runtime_code 空 = 内置默认 disguiser；
-- runtime 行缺/没了也回落 groovy（coalesce 一处兜底；**disguiser 实例行为不变**）。
select coalesce(rt.script_language, 'groovy') as "scriptLanguage"
  from mock_instance i
  left join mock_runtime rt on rt.code = i.runtime_code and rt.is_deleted = 0
 where i.id = ? and i.is_deleted = 0

-- name: mock.rule.list
select id, instance_id as "instanceId", name, method, path, resp_status as "respStatus", resp_headers as "respHeaders", resp_body as "respBody", delay_ms as "delayMs", enabled, order_index as "orderIndex", script_mode as "scriptMode", script_body as "scriptBody" from mock_rule where instance_id = ? and is_deleted = 0 order by order_index, id
-- name: mock.rule.exists
select id from mock_rule where id = ? and is_deleted = 0
-- name: mock.rule.insert
insert into mock_rule (instance_id, name, method, path, resp_status, resp_headers, resp_body, delay_ms, enabled, order_index, script_mode, script_body, create_time, update_time, is_deleted) values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 0)
-- name: mock.rule.update
update mock_rule set name = ?, method = ?, path = ?, resp_status = ?, resp_headers = ?, resp_body = ?, delay_ms = ?, enabled = ?, order_index = ?, script_mode = ?, script_body = ?, update_time = ? where id = ? and is_deleted = 0
-- name: mock.rule.delete
update mock_rule set is_deleted = 1, update_time = ? where id = ?
-- name: mock.rule.forPack
select a.id, a.name, a.method, a.path, a.resp_status as "respStatus", a.resp_body as "respBody", a.delay_ms as "delayMs", a.script_mode as "scriptMode", a.script_body as "scriptBody" from mock_rule a where a.instance_id = ? and a.is_deleted = 0 and a.enabled = 1 order by a.order_index, a.id

-- name: mock.config.value
-- 读平台基础配置里的一条（`sys_config`）——脚本合规检查的**规则集**存这儿（`mock.script.rules`）。
-- **读内核的 `sys_config`**：那是平台基础配置表，本来就在内核；本插件**只读不写**，
-- 不往内核加任何东西（制品库插件读 `artifact.categories` 是同一个范式）。
select config_value as `value` from sys_config where config_key = ?

-- 部署环境池（S-94）：池 + 成员（成员＝ops_node.id）。
-- **硬删**（不软删）：池名有唯一键，软删行仍占键 → 删过同名再建撞 1007（即 S-40 那类坑）；池是配置类
-- 小对象，直接删干净最省事（与 ops_node 硬删同口径）。
-- 【P5/S-215 池合并】挡板环境池已并入 ops_pool（成员表 ops_pool_node，域可见性 domains 含 MOCK）。
-- 池 CRUD 在 OpsPoolHandler；mock 只保留「实例的 nodeId ∈ 池成员」这一条校验读（消费方按 key 读属主表）。
-- name: mock.pool.members
select node_id as "nodeId" from ops_pool_node where pool_id = ? order by node_id
-- name: mock.instance.usagesByPool
-- 【S-234 P6 池侧】「谁在用这个池」：挡板实例挂池反查（ops 删池前的引用保护读这条）。
select name, project_id as "projectId" from mock_instance where pool_id = ? and is_deleted = 0
-- name: mock.instance.usagesByNode
-- 【S-234 P6 设备侧】「谁在用这台设备」之二：挡板实例的部署目标（ops 删设备前的引用保护读这条）。
select name from mock_instance where node_id = ? and is_deleted = 0

-- ============ 挡板运行时（S-234 P3）============
--
-- **「实现」是数据了**：disguiser 的协议常量（--mode=httpServer / 11000 / scripts/httpServer /
-- disguise.out / mock-{port} / hermitix-orbit-agent）此前固化在 ops 插件的 Java 常量里，
-- 换个实现要**改代码 + 改两个插件**。现在归到这张表 ⇒ 换实现 = 加一行数据。
--
-- **ops 侧按 key 读这张表**（同它读 artifact.* 的既有范式）：`OpsActionHandler` 用它
-- 拼装内置动作模板的参数默认值 ⇒ **ops 不再写死任何实现协议**。

-- name: mock.runtime.list
-- 运行时清单（前端「运行时」选择器的数据源）
select id, code, name, deploy_form as "deployForm", package_kind as "packageKind",
       artifact_category as "artifactCategory", script_language as "scriptLanguage",
       files, param_defaults as "paramDefaults", port_default as "portDefault",
       container_image as "containerImage", container_port as "containerPort",
       builtin, description
  from mock_runtime where is_deleted = 0 order by builtin desc, id

-- name: mock.runtime.get
select id, code, name, deploy_form as "deployForm", package_kind as "packageKind",
       artifact_category as "artifactCategory", script_language as "scriptLanguage",
       files, param_defaults as "paramDefaults", port_default as "portDefault",
       container_image as "containerImage", container_port as "containerPort",
       builtin, description
  from mock_runtime where code = ? and is_deleted = 0 limit 1

-- name: mock.runtime.existsCode
select count(1) as c from mock_runtime where code = ? and is_deleted = 0

-- name: mock.runtime.insertBuiltin
-- 内置运行时种子（幂等补种）：**唯一一处**内置实现的定义。
-- 内置行的 `builtin=1`（可改不可删）——但**种子按 code 幂等**，用户改过的不覆盖。
insert into mock_runtime (code, name, deploy_form, package_kind, artifact_category,
                           script_language, files, param_defaults, port_default,
                           container_image, container_port, builtin, description,
                           create_time, update_time, is_deleted)
values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 1, ?, ?, ?, 0)

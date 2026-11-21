-- 运维中心插件 SQL 目录：处理器按 key 引用（ctx.sql("xxx.*")），源码不含 SQL 字面量。
-- 片段类语句（以空格开头 / 结尾）与基础语句拼接使用，前导 / 尾随空格是语义的一部分，原样保留。
--
-- 本插件自持 4 张表：ops_node（机器）/ ops_action（可复用动作）/
-- ops_pipeline（编排，步骤内联 JSON）/ ops_run（一次运行，结果内联 JSON）；
-- 另加 ops_pool / ops_pool_node（资源池，S-98 阶段①：平台级的一组机器，跨域统一）。
-- **制品不在这**：字节与令牌归**制品库插件**的 `artifact` 表，本插件的处理器按 `artifact.*`
-- 引用（制品 2026-11-06 退出内核，改做公共组件插件）。制品本就跨域共用（压测引擎 / 挡板 / JDK
-- 都下发它），收敛成一处才不会各写一套下载与令牌。制品库不在时**只有制品那几个接口报错**
-- （S-209：早先用清单级 `requires: ["artifact"]`，粒度太粗，依赖不满足会让整个本域不生效）。
-- 设计决策见 .claude/decisions/2026-10-17-运维中心完全重新设计评审.md。

-- ============ ops_node ============

-- name: node.list
-- S-189：`kind` 已废除，改 `device_type`（指 ops_device_type.name）+ `device_params`（接入参数 JSON）。
-- 联表带出 access 与 **local_exec**：执行链据此判「同步执行还是走 PULL 通道」
-- （见 OpsSupport.isLocal）——**不再靠代码里写死的 LOCAL 白名单**（S-227）。
select n.id, n.name, n.device_type as "deviceType", n.device_params as "deviceParams",
       n.address, n.tags, n.description, n.status, n.last_seen as "lastSeen",
       n.create_time as "createTime",
       t.access as access, t.domain as domain, t.local_exec as "localExec"
  from ops_node n left join ops_device_type t on t.name = n.device_type
 order by n.id desc

-- name: node.insert
insert into ops_node (name, device_type, device_params, address, tags, description, status,
                      create_time, update_time)
values (?, ?, ?, ?, ?, ?, ?, ?, ?)

-- name: node.update
update ops_node set name = ?, device_type = ?, device_params = ?, address = ?, tags = ?,
                     description = ?, update_time = ? where id = ?

-- name: node.delete
delete from ops_node where id = ?

-- name: node.exists
select id from ops_node where id = ?

-- name: node.existsName
select count(1) as c from ops_node where name = ?

-- name: node.existsNameExcl
-- 改名查重：撞**别的**机器才算冲突（排除自己）——与 node.existsName 合用构成「新建/改名同口径」
select count(1) as c from ops_node where name = ? and id <> ?

-- name: node.usage.byPool
-- 【S-234 P6 设备侧】「谁在用这台设备」之一：池成员关系（ops_pool_node 指向它）。
-- 软删池不算在用：池都没了，成员关系只是孤儿行，不该拦住删设备。
select p.name as name from ops_pool_node pn join ops_pool p on p.id = pn.pool_id
 where pn.node_id = ? and p.is_deleted = 0

-- name: node.byName
-- agent 按名认领（S-95 身份桥）：access 也要带出来（判同步 / 远程执行）
select n.id, n.name, n.device_type as "deviceType", n.device_params as "deviceParams",
       n.status, t.access as access
  from ops_node n left join ops_device_type t on t.name = n.device_type
 where n.name = ?

-- name: node.beat
update ops_node set status = 'ONLINE', last_seen = ?, update_time = ? where id = ?

-- name: device.typeExists
select count(1) as c from ops_device_type where name = ?

-- ============ ops_device_type ============

-- name: deviceType.list
select id, name, domain, access, local_exec as "localExec", param_schema as "paramSchema",
       builtin, description, create_time as "createTime"
  from ops_device_type order by builtin desc, id

-- name: deviceType.get
select id, name, domain, access, local_exec as "localExec", param_schema as "paramSchema",
       builtin, description
  from ops_device_type where id = ?

-- name: deviceType.existsName
select count(1) as c from ops_device_type where name = ?

-- name: deviceType.usedByNodes
-- 删除保护：还有设备挂在该类型下就不许删
select count(1) as c from ops_node where device_type = ?

-- name: deviceType.insertBuiltin
-- 内置类型种子：**8 列 / 8 个 ?**（name·domain·access·local_exec·param_schema·builtin·desc·time×2）
insert into ops_device_type (name, domain, access, local_exec, param_schema, builtin, description,
                             create_time, update_time)
values (?, ?, ?, ?, ?, 1, ?, ?, ?)

-- name: deviceType.insert
-- 自定义类型：**8 列 / 8 个 ?**（同上，builtin 固定 0）
insert into ops_device_type (name, domain, access, local_exec, param_schema, builtin, description,
                             create_time, update_time)
values (?, ?, ?, ?, ?, 0, ?, ?, ?)

-- name: deviceType.update
-- **7 个 ?**（name·domain·access·local_exec·param_schema·description·update_time）+ id
update ops_device_type set name = ?, domain = ?, access = ?, local_exec = ?,
                           param_schema = ?, description = ?, update_time = ?
where id = ? and builtin = 0

-- name: deviceType.delete
delete from ops_device_type where id = ? and builtin = 0

-- ============ ops_action ============

-- ============ 动作 = ActionTemplate 资源（S-309 R3-2）============
-- 存储切 ops_resource 单表：name=动作名，labels{category,builtin}，
-- spec{code,kind,description,example,command,stopCommand,interpreter,artifactId,effect,params,defaultPort,config}，
-- status{phase:Active}。**SQL 层零方言 JSON 函数**（H2 实证 json_extract/json_set 不存在）——
-- spec/labels/status 原文列直查，拆装在 OpsActionHandler 侧用 Jackson 完成；
-- code 的查重也在 handler 侧过滤（code 在 spec 内，SQL 够不着）；旧 16 列形状由 handler 的
-- flatten 逐字段还原（前端零改动）。V4 迁移负责把 R1 有损映射的字段补全（按名 join ops_action）。

-- name: action.list
select id, name, labels, spec, status from ops_resource where kind = 'ActionTemplate' order by id desc

-- name: action.select
select id, name, labels, spec, status from ops_resource where kind = 'ActionTemplate' and id = ?

-- name: action.byName
select id, name, labels, spec, status from ops_resource where kind = 'ActionTemplate' and name = ? limit 1

-- name: action.existsName
select count(1) as c from ops_resource where kind = 'ActionTemplate' and name = ?

-- name: action.existsNameExcl
-- 改名查重：撞**别的**动作才算冲突（排除自己）——与 action.existsName 合用构成「新建/改名同口径」
select count(1) as c from ops_resource where kind = 'ActionTemplate' and name = ? and id <> ?

-- name: action.insert
-- 8 个 ?：name·labels·spec·status·uid·creator·create_time·modify_time（labels/spec/status 由 handler 组 JSON 文本）
insert into ops_resource (kind, name, namespace, labels, spec, status, generation, uid, creator, create_time, modify_time)
values ('ActionTemplate', ?, 'default', ?, ?, ?, 1, ?, ?, ?, ?)

-- name: action.update
-- 6 个 ?：labels·spec·status·name·modify_time·id（**改名是受支持的操作**——
-- existsNameExcl 就是它的查重闸；generation 自增与 R1 统一资源 API 同口径）
update ops_resource set labels = ?, spec = ?, status = ?, name = ?, generation = generation + 1, modify_time = ?
where kind = 'ActionTemplate' and id = ?

-- name: action.delete
delete from ops_resource where kind = 'ActionTemplate' and id = ?
-- ============ 脚本解释器（S-227）============

-- name: interpreter.list
-- 解释器清单（数据化）：code / 名称 / 扩展名 / **命令模板** / 内置标记
select id, code, name, extension, command, builtin, description,
       create_time as "createTime" from ops_interpreter order by builtin desc, id

-- name: interpreter.get
select id, code, name, extension, command, builtin, description
  from ops_interpreter where id = ?

-- name: interpreter.byCode
-- 按 code 取一条（执行链据此取命令模板）；取不到返回空行
select id, code, name, extension, command, builtin, description
  from ops_interpreter where code = ? limit 1

-- name: interpreter.existsCode
select count(1) as c from ops_interpreter where code = ?

-- name: interpreter.insertBuiltin
-- 内置解释器种子：**7 列 / 7 个 ?**（code·name·extension·command·builtin·desc·time×2）
insert into ops_interpreter (code, name, extension, command, builtin, description,
                             create_time, update_time)
values (?, ?, ?, ?, 1, ?, ?, ?)

-- name: interpreter.insert
-- 自定义解释器：**7 列 / 7 个 ?**（同上，builtin 固定 0）
insert into ops_interpreter (code, name, extension, command, builtin, description,
                             create_time, update_time)
values (?, ?, ?, ?, 0, ?, ?, ?)

-- name: interpreter.update
-- **6 个 ?**（code·name·extension·command·description·update_time）+ id
update ops_interpreter set code = ?, name = ?, extension = ?, command = ?, description = ?,
                           update_time = ? where id = ? and builtin = 0

-- name: interpreter.delete
delete from ops_interpreter where id = ? and builtin = 0


-- 内置动作种子（S-92b）：挡板部署/停止/下发三条命令模板——「挡板工具」页引用，
-- 编排步骤把它们渲染到目标机执行。**模板行是数据**（category='内置' 只是标记，
-- 可在动作管理页改/删）：`{参数名}` 由编排步骤的 params 填（OpsSupport.render）。
-- 工具面（app 与 agent 镜像均已装）：curl / java / python3；无 unzip——下发用 python3 解 zip。
-- 部署：拉包 → 停旧 → 起新（nohup 后台）；停止：ps + kill（slim 镜像无 pkill 保证）；
-- 下发：zip base64 内联落盘到 scripts/httpServer/，disguiser 5s 热加载。
-- 模板文本在 OpsActionHandler.seedBuiltinActions（种完即数据，代码只供初值）。


-- ============ 编排 = Pipeline 资源 / 运行 = Run 资源（S-309 R3-3）============
-- 存储切 ops_resource 单表：name=编排名，spec{description,steps,inputs}，status{phase:Active}；
-- Run：name=run-<uid8>，labels{pipeline:编排名}，spec{pipelineId,pipelineName}，
--      status{phase:RUNNING|SUCCESS|FAILED, results, passed, failed, triggerBy, startTime, endTime}。
-- **SQL 层零方言 JSON 函数**——spec/status 原文列直查，拆装/过滤在 Java 侧
-- （OpsSupport.flattenPipeline / flattenRun；history 与 runningIds 的过滤也在 Java 侧）。

-- name: pipeline.list
select id, name, spec, status, create_time as "createTime" from ops_resource
where kind = 'Pipeline' order by id desc

-- name: pipeline.select
select id, name, spec, status, create_time as "createTime" from ops_resource
where kind = 'Pipeline' and id = ?

-- name: pipeline.existsName
select count(1) as c from ops_resource where kind = 'Pipeline' and name = ?

-- name: pipeline.existsNameExcl
-- 改名查重：撞**别的**编排才算冲突（排除自己）——与 pipeline.existsName 合用构成「新建/改名同口径」
select count(1) as c from ops_resource where kind = 'Pipeline' and name = ? and id <> ?

-- name: pipeline.insert
-- 6 个 ?：name·spec·status·uid·creator·times×2（labels 为 null——编排无需标签维度）
insert into ops_resource (kind, name, namespace, labels, spec, status, generation, uid, creator, create_time, modify_time)
values ('Pipeline', ?, 'default', null, ?, ?, 1, ?, ?, ?, ?)

-- name: pipeline.update
-- 5 个 ?：name·spec·status·modify_time·id（**改名是受支持的操作**——existsNameExcl 是它的查重闸）
update ops_resource set name = ?, spec = ?, status = ?, generation = generation + 1, modify_time = ?
where kind = 'Pipeline' and id = ?

-- name: pipeline.delete
delete from ops_resource where kind = 'Pipeline' and id = ?

-- name: run.insert
-- 8 个 ?：name·labels·spec·status·uid·creator·times×2
insert into ops_resource (kind, name, namespace, labels, spec, status, generation, uid, creator, create_time, modify_time)
values ('Run', ?, 'default', ?, ?, ?, 1, ?, ?, ?, ?)

-- name: run.select
select id, name, labels, spec, status from ops_resource where kind = 'Run' and id = ?

-- name: run.listAll
-- history 与 agent 轮询都取全量后 Java 侧过滤（spec.pipelineId / status.phase 在 JSON 内，SQL 够不着）
select id, name, labels, spec, status from ops_resource where kind = 'Run' order by id desc

-- name: run.updateStatus
-- 3 个 ?：status·modify_time·id（results/passed/failed/endTime 都在 status JSON 内整列落回）
update ops_resource set status = ?, generation = generation + 1, modify_time = ?
where kind = 'Run' and id = ?

-- name: run.delete
delete from ops_resource where kind = 'Run' and id = ?

-- name: pool.list
select id, name, `form`, domains, node_kind as "nodeKind", scope, project_id as "projectId", work_type as "workType", description, update_time as "updateTime" from ops_pool where is_deleted = 0 order by id desc
-- name: pool.get
select id, name, `form`, domains, node_kind as "nodeKind", scope, project_id as "projectId", work_type as "workType", description, update_time as "updateTime" from ops_pool where id = ? and is_deleted = 0
-- name: pool.exists
select id from ops_pool where id = ? and is_deleted = 0
-- name: pool.existsName
select count(1) as c from ops_pool where name = ? and is_deleted = 0
-- name: pool.existsNameExcl
select count(1) as c from ops_pool where name = ? and is_deleted = 0 and id <> ?
-- name: pool.insert
insert into ops_pool (name, `form`, domains, node_kind, scope, project_id, work_type, description, create_time, update_time) values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
-- name: pool.update
update ops_pool set name = ?, `form` = ?, domains = ?, node_kind = ?, scope = ?, project_id = ?, work_type = ?, description = ?, update_time = ? where id = ? and is_deleted = 0
-- name: pool.softDelete
update ops_pool set is_deleted = 1, name = concat(name, '#deleted-', id), update_time = ? where id = ? and is_deleted = 0
-- name: pool.members
select node_id as "nodeId", role from ops_pool_node where pool_id = ? order by node_id
-- name: pool.memberAdd
insert into ops_pool_node (pool_id, node_id, role) values (?, ?, ?)
-- name: pool.memberClear
delete from ops_pool_node where pool_id = ?
-- name: pool.schedGet
select mode, strategy, max_concurrency as "maxConcurrency" from ops_pool_sched where pool_id = ?
-- name: pool.schedUpdate
update ops_pool_sched set mode = ?, strategy = ?, max_concurrency = ? where pool_id = ?
-- name: pool.schedInsert
insert into ops_pool_sched (pool_id, mode, strategy, max_concurrency) values (?, ?, ?, ?)
-- name: pool.schedDelete
delete from ops_pool_sched where pool_id = ?


-- name: ops.resource.kindList
select kind, plural, description from ops_resource_kind order by kind

-- name: ops.resource.kindByPlural
select kind, plural, description from ops_resource_kind where plural = ?

-- name: ops.resource.byKind
-- LIST：按 kind + 可选 labelSelector（k=v 单键或 k1=v1,k2=v2 全匹配）
select id, kind, name, namespace, labels, annotations, spec, status, generation, uid, creator, create_time as "createTime", modify_time as "modifyTime"
  from ops_resource where kind = ? order by name

-- name: ops.resource.byName
select id, kind, name, namespace, labels, annotations, spec, status, generation, uid, creator, create_time as "createTime", modify_time as "modifyTime"
  from ops_resource where kind = ? and name = ? limit 1

-- name: ops.resource.byId
select id, kind, name, namespace, labels, annotations, spec, status, generation, uid, creator, create_time as "createTime", modify_time as "modifyTime"
  from ops_resource where id = ?

-- name: ops.resource.insert
insert into ops_resource (kind, name, namespace, labels, annotations, spec, status, generation, uid, creator, create_time, modify_time)
values (?, ?, ?, ?, ?, ?, ?, 1, replace(uuid(), '-', ''), ?, ?, ?)

-- name: ops.resource.update
-- PATCH：spec/labels/annotations 覆盖 + generation 自增（乐观并发的基础）
update ops_resource set labels = ?, annotations = ?, spec = ?, status = ?, generation = generation + 1, modify_time = ? where kind = ? and name = ? and namespace = ?

-- name: ops.resource.delete
delete from ops_resource where kind = ? and name = ? and namespace = ?

-- name: ops.resource.touch
update ops_resource set status = ?, modify_time = ? where kind = ? and name = ?
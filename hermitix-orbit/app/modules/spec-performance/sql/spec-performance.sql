-- spec-performance 插件 SQL 目录：代码按 key 引用（ctx.sql("spec-performance.*")），源码里不含任何 SQL 字面量。
-- 片段类语句（以空格开头，如 scenario.listWhere / scenario.listOrder）与基础语句拼接使用，**前导空格是语义的一部分**。

-- name: spec-performance.config.value
select config_value as `value` from sys_config where config_key = ?
-- name: spec-performance.config.update
update sys_config set config_value = ? where config_key = ?
-- name: spec-performance.config.insert
insert into sys_config (config_key, config_value) values (?, ?)

-- name: spec-performance.project.slug
select slug from sys_project where id = ?

-- name: spec-performance.iteration.idExists
select id from sys_project_iteration where id = ? and project_id = ? and is_deleted = 0
-- name: spec-performance.iteration.list
select id, name, code, status from sys_project_iteration where project_id = ? and is_deleted = 0 order by (start_date is null), start_date desc, id desc

-- name: spec-performance.node.get
-- S-309 R2：执行机=Machine 资源（ops_resource）——spec/status 原文列直查，handler 侧 Jackson 拆装
--（H2 实证：json_value/json_extract/json_set 不存在；json 列收字符串、读回 byte[]，方言函数一律不碰）
select id, name, spec as "specJson", status as "statusJson" from ops_resource where kind = 'Machine' and id = ?

-- name: spec-performance.scenario.idExists
select id from perf_scenario where id = ? and project_id = ? and work_type = ? and is_deleted = 0
-- name: spec-performance.scenario.idName
select id, name from perf_scenario where id = ? and project_id = ? and work_type = ? and is_deleted = 0
-- name: spec-performance.scenario.get
select * from perf_scenario where id = ?
-- name: spec-performance.scenario.name
select name from perf_scenario where id = ?
-- name: spec-performance.scenario.detail
select perf_scenario.id, perf_scenario.name, perf_scenario.description, perf_scenario.engine as engine, perf_scenario.script_path as "scriptPath", perf_scenario.creator, perf_scenario.create_time as "createTime", perf_scenario.update_time as "updateTime" from perf_scenario where perf_scenario.id = ? and perf_scenario.project_id = ? and perf_scenario.work_type = ? and perf_scenario.is_deleted = 0
-- name: spec-performance.scenario.insert
insert into perf_scenario (project_id, work_type, name, description, engine, script_path, creator, create_time, update_time, is_deleted) values (?, ?, ?, ?, ?, ?, ?, ?, ?, 0)
-- name: spec-performance.scenario.update
update perf_scenario set name = ?, description = ?, engine = ?, script_path = ?, update_time = ? where id = ?
-- name: spec-performance.scenario.updateScriptPath
update perf_scenario set script_path = ?, update_time = ? where id = ?
-- name: spec-performance.scenario.updateEngine
update perf_scenario set engine = ?, update_time = ? where id = ?
-- name: spec-performance.scenario.softDelete
update perf_scenario set is_deleted = 1, name = ?, update_time = ? where id = ? and project_id = ? and work_type = ? and is_deleted = 0
-- name: spec-performance.scenario.idByName
select id from perf_scenario where project_id = ? and work_type = ? and name = ? and is_deleted = 0
-- name: spec-performance.scenario.idByNameExcl
select id from perf_scenario where project_id = ? and work_type = ? and name = ? and is_deleted = 0 and id <> ?
-- name: spec-performance.scenario.list
select perf_scenario.id, perf_scenario.name, perf_scenario.description, perf_scenario.engine as engine, perf_scenario.script_path as "scriptPath", perf_scenario.creator, perf_scenario.create_time as "createTime", perf_scenario.update_time as "updateTime" from perf_scenario
-- name: spec-performance.scenario.listCount
select count(*) from perf_scenario
-- name: spec-performance.scenario.listWhere
 where is_deleted = 0 and project_id = ? and work_type = ?
-- name: spec-performance.scenario.listWhere.keyword
 and (name like ? or description like ?)
-- name: spec-performance.scenario.listOrder
 order by perf_scenario.id desc

-- 项目的**测试目的**字典（S-100）：项目维度，**编排**的「测试目的」从此选（S-138）。软删；重名在代码按 is_deleted=0 判。
-- name: spec-performance.testPurpose.list
select id, name, description, library_id as "libraryId", order_index as "orderIndex" from perf_test_purpose where project_id = ? and is_deleted = 0 order by order_index, id
-- name: spec-performance.testPurpose.countEver
-- **含软删**计数（幂等种子的判据）：本项目**从未有过**任何行才种默认清单。
-- 若只数 is_deleted=0，用户把字典删光后下次打开又会被自动补回来——把用户刻意的清空当成「还没种过」（S-203）。
select count(*) as c from perf_test_purpose where project_id = ?
-- name: spec-performance.testPurpose.idByName
select id from perf_test_purpose where project_id = ? and name = ? and is_deleted = 0
-- name: spec-performance.testPurpose.idByNameExcl
select id from perf_test_purpose where project_id = ? and name = ? and is_deleted = 0 and id <> ?
-- name: spec-performance.testPurpose.idExists
select id from perf_test_purpose where id = ? and project_id = ? and is_deleted = 0
-- name: spec-performance.testPurpose.byId
select name, description from perf_test_purpose where id = ? and project_id = ? and is_deleted = 0
-- name: spec-performance.testPurpose.maxOrder
select coalesce(max(order_index), -1) as m from perf_test_purpose where project_id = ? and is_deleted = 0
-- name: spec-performance.testPurpose.insert
insert into perf_test_purpose (project_id, name, description, order_index, library_id, create_time, update_time, is_deleted) values (?, ?, ?, ?, ?, ?, ?, 0)
-- name: spec-performance.testPurpose.update
update perf_test_purpose set name = ?, description = ?, update_time = ? where id = ?
-- name: spec-performance.testPurpose.softDelete
update perf_test_purpose set is_deleted = 1, update_time = ? where id = ? and is_deleted = 0

-- name: spec-performance.advanced.get
-- **带 `capOverrides`**（S-234 P4 / S-229 ②）：本场景覆盖引擎的能力集（空 = 继承引擎默认）。
select connect_timeout_ms as "connectTimeoutMs", response_timeout_ms as "responseTimeoutMs", aggregate_sec as "aggregateSec", response_codes as "responseCodes", cap_overrides as "capOverrides", advanced_extra as "advancedExtra" from perf_scenario_advanced where scenario_id = ?
-- name: spec-performance.advanced.getRaw
select * from perf_scenario_advanced where scenario_id = ?
-- name: spec-performance.advanced.update
-- **7 列 / 7 个 ?**（加了 cap_overrides、advanced_extra ⇒ +2；占位符数与列序要逐条核——
-- 漏改在 MySQL 报 No value specified for parameter N，SQLite 不报 ⇒ 整块白掉而单测全绿）。
update perf_scenario_advanced set connect_timeout_ms = ?, response_timeout_ms = ?, aggregate_sec = ?, response_codes = ?, cap_overrides = ?, advanced_extra = ?, update_time = ? where scenario_id = ?
-- name: spec-performance.advanced.insert
-- **8 列 / 8 个 ?**（加了 cap_overrides、advanced_extra ⇒ +2）
insert into perf_scenario_advanced (scenario_id, connect_timeout_ms, response_timeout_ms, aggregate_sec, response_codes, cap_overrides, advanced_extra, update_time) values (?, ?, ?, ?, ?, ?, ?, ?)

-- name: spec-performance.log.get
select log_level as "logLevel" from perf_scenario_log where scenario_id = ?
-- name: spec-performance.log.update
update perf_scenario_log set log_level = ?, update_time = ? where scenario_id = ?
-- name: spec-performance.log.insert
insert into perf_scenario_log (scenario_id, log_level, update_time) values (?, ?, ?)

-- name: spec-performance.engine.get
select jmeter_version as jmeter, jdk_version as jdk,
       jmeter_pack_id as "jmeterPackId", jdk_pack_id as "jdkPackId"
from perf_scenario_engine where scenario_id = ?
-- name: spec-performance.engine.getRaw
select * from perf_scenario_engine where scenario_id = ?
-- S-222：加两列 pack 引用（选了哪个已登记的安装包）。
-- **version 两列仍存目录名**——`ExecutionClaim` 下发的 {jmeter,jdk} 要的就是目录名，
-- 保留它 ⇒ claim 与 agent 一行不改。
-- name: spec-performance.engine.update
update perf_scenario_engine set jmeter_version = ?, jdk_version = ?, jmeter_pack_id = ?, jdk_pack_id = ?, update_time = ? where scenario_id = ?
-- name: spec-performance.engine.insert
insert into perf_scenario_engine (scenario_id, jmeter_version, jdk_version, jmeter_pack_id, jdk_pack_id, update_time) values (?, ?, ?, ?, ?, ?)

-- name: spec-performance.resultSink.get
select enabled, sink_type as "sinkType", endpoint, target, username, secret, table_name as "tableName", columns_spec as "columnsSpec", batch_size as "batchSize" from perf_scenario_result_sink where scenario_id = ?
-- name: spec-performance.resultSink.secret
select secret from perf_scenario_result_sink where scenario_id = ?
-- name: spec-performance.resultSink.update
update perf_scenario_result_sink set enabled = ?, sink_type = ?, endpoint = ?, target = ?, username = ?, secret = ?, table_name = ?, columns_spec = ?, batch_size = ?, update_time = ? where scenario_id = ?
-- name: spec-performance.resultSink.insert
insert into perf_scenario_result_sink (scenario_id, enabled, sink_type, endpoint, target, username, secret, table_name, columns_spec, batch_size, update_time) values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)

-- name: spec-performance.domain.list
select domain, ip, enabled from perf_domain_binding where scenario_id = ? order by order_index, id
-- name: spec-performance.domain.listEnabled
select domain, ip from perf_domain_binding where scenario_id = ? and enabled = 1 order by order_index
-- name: spec-performance.domain.deleteByScenario
delete from perf_domain_binding where scenario_id = ?
-- name: spec-performance.domain.insert
insert into perf_domain_binding (scenario_id, domain, ip, enabled, order_index) values (?, ?, ?, ?, ?)

-- name: spec-performance.csvDataset.list
select f.id as "fileId", f.filename, coalesce(c.split, 0) as split, coalesce(c.include_header, 0) as "includeHeader" from perf_scenario_file f left join perf_csv_dataset c on c.file_id = f.id where f.scenario_id = ? and f.kind = 'DATA' order by f.id
-- name: spec-performance.csvDataset.deleteByScenario
delete from perf_csv_dataset where scenario_id = ?
-- name: spec-performance.csvDataset.insert
insert into perf_csv_dataset (scenario_id, file_id, split, include_header, order_index) values (?, ?, ?, ?, ?)

-- name: spec-performance.variable.list
select kind, name, `value`, enabled from perf_variable where scenario_id = ? order by order_index, id
-- name: spec-performance.variable.deleteByScenario
delete from perf_variable where scenario_id = ?
-- name: spec-performance.variable.insert
insert into perf_variable (scenario_id, kind, name, `value`, enabled, order_index) values (?, ?, ?, ?, ?, ?)

-- name: spec-performance.scenarioFile.idInScenarioData
select id from perf_scenario_file where id = ? and scenario_id = ? and kind = 'DATA'
-- name: spec-performance.scenarioFile.idDataByName
select id from perf_scenario_file where scenario_id = ? and kind = 'DATA' and filename = ?
-- name: spec-performance.scenarioFile.idByName
select id from perf_scenario_file where scenario_id = ? and filename = ?
-- name: spec-performance.scenarioFile.idByNameExcl
select id from perf_scenario_file where scenario_id = ? and filename = ? and id <> ?
-- name: spec-performance.scenarioFile.idByNameKind
select id from perf_scenario_file where scenario_id = ? and kind = ? and filename = ?
-- name: spec-performance.scenarioFile.countByKind
select count(*) from perf_scenario_file where scenario_id = ? and kind = ?
-- name: spec-performance.scenarioFile.idPath
select id, stored_path as "storedPath" from perf_scenario_file where id = ? and project_id = ? and work_type = ?
-- name: spec-performance.scenarioFile.namePath
select filename, stored_path as "storedPath" from perf_scenario_file where id = ? and project_id = ? and work_type = ?
-- name: spec-performance.scenarioFile.editInfo
-- 在线编辑用（S-117）：要 scenarioId 才能算出存储命名空间（与 FileUpload 同口径）
select filename, stored_path as "storedPath", scenario_id as "scenarioId" from perf_scenario_file where id = ? and project_id = ? and work_type = ?
-- name: spec-performance.scenarioFile.setStoredPath
update perf_scenario_file set stored_path = ? where id = ?
-- name: spec-performance.scenarioFile.idNameInScenario
select id, filename from perf_scenario_file where id = ? and scenario_id = ? and project_id = ? and work_type = ?
-- name: spec-performance.scenarioFile.detailInScenario
select id, kind, filename, stored_path as "storedPath" from perf_scenario_file where id = ? and scenario_id = ? and project_id = ? and work_type = ?
-- name: spec-performance.scenarioFile.detailScoped
select id, scenario_id as "scenarioId", kind, filename, stored_path as "storedPath" from perf_scenario_file where id = ? and project_id = ? and work_type = ?
-- name: spec-performance.scenarioFile.idsInScenario
select id from perf_scenario_file where scenario_id = ? and project_id = ? and work_type = ?
-- name: spec-performance.scenarioFile.latestJmx
select filename, stored_path as "storedPath" from perf_scenario_file where scenario_id = ? and project_id = ? and work_type = ? and kind = 'JMX' order by id desc limit 1
-- name: spec-performance.scenarioFile.listEnabled
select f.id, f.kind, f.filename, f.stored_path as "storedPath" from perf_scenario_file f left join perf_file_state st on st.file_id = f.id where f.scenario_id = ? and coalesce(st.enabled, 1) = 1 order by f.id
-- name: spec-performance.scenarioFile.updateScript
-- S-98b 遗留修复：保存脚本版本时把场景的 JMX 文件行指到当前版本字节——文件行与版本链收敛，
-- 执行机 claim/内容接口任何通道都拿「生效版本」（此前文件行只在上传时写，编辑保存的版本到不了执行机）。
update perf_scenario_file set stored_path = ?, size = ? where scenario_id = ? and kind = 'JMX'
-- name: spec-performance.scenarioFile.listProject
select f.id, f.scenario_id as "scenarioId", s.name as "scenarioName", f.kind, f.filename, f.size, f.creator, f.create_time as "createTime", coalesce(st.enabled, 1) as enabled from perf_scenario_file f left join perf_scenario s on s.id = f.scenario_id left join perf_file_state st on st.file_id = f.id where f.project_id = ? and f.work_type = ? order by f.id desc limit 500
-- name: spec-performance.scenarioFile.list
select f.id, f.kind, f.filename, f.size, f.creator, f.create_time as "createTime", case when f.filename = (select v.filename from perf_script_version v where v.scenario_id = f.scenario_id order by v.version desc limit 1) then 1 else 0 end as active, coalesce(st.enabled, 1) as enabled from perf_scenario_file f left join perf_file_state st on st.file_id = f.id where f.scenario_id = ? and f.project_id = ? and f.work_type = ? order by f.id desc
-- name: spec-performance.scenarioFile.insert
insert into perf_scenario_file (project_id, work_type, scenario_id, kind, filename, stored_path, size, creator, create_time) values (?, ?, ?, ?, ?, ?, ?, ?, ?)
-- name: spec-performance.scenarioFile.insertData
insert into perf_scenario_file (project_id, work_type, scenario_id, kind, filename, stored_path, size, creator, create_time) values (?, ?, ?, 'DATA', ?, ?, ?, ?, ?)
-- name: spec-performance.scenarioFile.delete
delete from perf_scenario_file where id = ?
-- name: spec-performance.scenarioFile.rename
update perf_scenario_file set filename = ? where id = ?

-- name: spec-performance.fileState.update
update perf_file_state set enabled = ? where file_id = ?
-- name: spec-performance.fileState.insert
insert into perf_file_state (file_id, enabled) values (?, ?)

-- name: spec-performance.scriptVersion.maxVersion
select coalesce(max(version), 0) as v from perf_script_version where scenario_id = ?
-- name: spec-performance.scriptVersion.maxNonNull
select max(version) as v from perf_script_version where scenario_id = ?
-- name: spec-performance.scriptVersion.latestAll
select * from perf_script_version where scenario_id = ? order by version desc limit 1
-- name: spec-performance.scriptVersion.latestPath
select v.filename, v.stored_path as "storedPath" from perf_script_version v join perf_scenario s on s.id = v.scenario_id where v.scenario_id = ? and s.project_id = ? and s.work_type = ? order by v.version desc limit 1
-- name: spec-performance.scriptVersion.byId
select v.filename, v.stored_path as "storedPath" from perf_script_version v join perf_scenario s on s.id = v.scenario_id where v.id = ? and v.scenario_id = ? and s.project_id = ? and s.work_type = ?
-- name: spec-performance.scriptVersion.list
select v.id, v.version, v.filename, v.note, v.creator, v.create_time as "createTime" from perf_script_version v join perf_scenario s on s.id = v.scenario_id where v.scenario_id = ? and s.project_id = ? and s.work_type = ? order by v.version desc
-- name: spec-performance.scriptVersion.rename
update perf_script_version set filename = ? where scenario_id = ? and version = ? and filename = ?
-- name: spec-performance.scriptVersion.insert
insert into perf_script_version (scenario_id, version, filename, stored_path, note, creator, create_time) values (?, ?, ?, ?, ?, ?, ?)
-- name: spec-performance.scriptVersion.byIdWithVersion
select v.filename, v.version, v.stored_path as "storedPath" from perf_script_version v join perf_scenario s on s.id = v.scenario_id where v.id = ? and v.scenario_id = ? and s.project_id = ? and s.work_type = ?

-- 生效脚本版本指针（S-18）：切版本＝改指、不落新版本；缺行＝回落「最新版本」。
-- name: spec-performance.activeScript.get
select version_id as "versionId" from perf_scenario_active_script where scenario_id = ?
-- name: spec-performance.activeScript.set
update perf_scenario_active_script set version_id = ?, update_time = ? where scenario_id = ?
-- name: spec-performance.activeScript.insert
insert into perf_scenario_active_script (scenario_id, version_id, update_time) values (?, ?, ?)

-- 脚本「工作副本」（S-103）：编辑改动先落这里、**不产生版本**；点「保存」才提交成版本（提交后删本行）。
-- name: spec-performance.scriptDraft.get
select filename, content from perf_scenario_script_draft where scenario_id = ?
-- name: spec-performance.scriptDraft.update
update perf_scenario_script_draft set filename = ?, content = ?, update_time = ? where scenario_id = ?
-- name: spec-performance.scriptDraft.insert
insert into perf_scenario_script_draft (scenario_id, filename, content, update_time) values (?, ?, ?, ?)
-- name: spec-performance.scriptDraft.delete
delete from perf_scenario_script_draft where scenario_id = ?

-- ── 场景复制（S-102）：把源场景的配置整体拷到**新场景**（新 scenario_id 由调用方给；参数：(新id, 源id)）──
-- name: spec-performance.duplicate.nameExists
select count(1) as c from perf_scenario where project_id = ? and work_type = ? and name = ? and is_deleted = 0
-- name: spec-performance.duplicate.advanced
insert into perf_scenario_advanced (scenario_id, connect_timeout_ms, response_timeout_ms, aggregate_sec, response_codes, update_time) select ?, connect_timeout_ms, response_timeout_ms, aggregate_sec, response_codes, update_time from perf_scenario_advanced where scenario_id = ?
-- name: spec-performance.duplicate.log
insert into perf_scenario_log (scenario_id, log_level, update_time) select ?, log_level, update_time from perf_scenario_log where scenario_id = ?
-- name: spec-performance.duplicate.threadGroup
insert into perf_thread_group (scenario_id, name, num_threads, ramp_up_sec, duration_sec, selected, order_index) select ?, name, num_threads, ramp_up_sec, duration_sec, selected, order_index from perf_thread_group where scenario_id = ?
-- name: spec-performance.duplicate.groupPressure
insert into perf_group_pressure (scenario_id, group_name, users, mode, loops, duration_sec, ramp_up_sec, delay_sec, on_error, update_time) select ?, group_name, users, mode, loops, duration_sec, ramp_up_sec, delay_sec, on_error, update_time from perf_group_pressure where scenario_id = ?
-- name: spec-performance.duplicate.groupPressureExt
insert into perf_group_pressure_ext (scenario_id, group_name, step_sec, rps_enabled, rps_limit, alloc_strategy) select ?, group_name, step_sec, rps_enabled, rps_limit, alloc_strategy from perf_group_pressure_ext where scenario_id = ?
-- name: spec-performance.duplicate.engine
insert into perf_scenario_engine (scenario_id, jmeter_version, jdk_version, jmeter_pack_id, jdk_pack_id, update_time) select ?, jmeter_version, jdk_version, jmeter_pack_id, jdk_pack_id, update_time from perf_scenario_engine where scenario_id = ?
-- name: spec-performance.duplicate.env
insert into perf_scenario_env (scenario_id, env_key, env_value, create_time) select ?, env_key, env_value, create_time from perf_scenario_env where scenario_id = ?
-- name: spec-performance.duplicate.domain
insert into perf_domain_binding (scenario_id, domain, ip, enabled, order_index) select ?, domain, ip, enabled, order_index from perf_domain_binding where scenario_id = ?
-- name: spec-performance.duplicate.variable
insert into perf_variable (scenario_id, kind, name, `value`, enabled, order_index) select ?, kind, name, `value`, enabled, order_index from perf_variable where scenario_id = ?
-- name: spec-performance.duplicate.runExt
insert into perf_scenario_run_ext (scenario_id, pool, auto_stop, delay_sec) select ?, pool, auto_stop, delay_sec from perf_scenario_run_ext where scenario_id = ?
-- name: spec-performance.duplicate.resultSink
insert into perf_scenario_result_sink (scenario_id, enabled, sink_type, endpoint, target, username, secret, table_name, columns_spec, batch_size, update_time) select ?, enabled, sink_type, endpoint, target, username, secret, table_name, columns_spec, batch_size, update_time from perf_scenario_result_sink where scenario_id = ?
-- name: spec-performance.duplicate.poolRef
insert into perf_scenario_pool_ref (scenario_id, pool_id) select ?, pool_id from perf_scenario_pool_ref where scenario_id = ?

-- name: spec-performance.env.list
select e.id, e.env_key as "envKey", e.env_value as "envValue" from perf_scenario_env e join perf_scenario s on s.id = e.scenario_id where e.scenario_id = ? and s.project_id = ? and s.work_type = ? and s.is_deleted = 0 order by e.id
-- name: spec-performance.env.listByScenario
select env_key as "envKey", env_value as "envValue" from perf_scenario_env where scenario_id = ? order by env_key
-- name: spec-performance.env.update
update perf_scenario_env set env_value = ? where scenario_id = ? and env_key = ?
-- name: spec-performance.env.insert
insert into perf_scenario_env (scenario_id, env_key, env_value, create_time) values (?, ?, ?, ?)
-- name: spec-performance.env.deleteOwned
delete from perf_scenario_env where id = ? and scenario_id in (select id from perf_scenario where project_id = ? and work_type = ?)

-- name: spec-performance.threadGroup.countSelected
select count(*) from perf_thread_group where scenario_id = ? and selected = 1
-- name: spec-performance.threadGroup.listAll
select * from perf_thread_group where scenario_id = ? order by order_index, id
-- name: spec-performance.threadGroup.nameSelected
select name, selected from perf_thread_group where scenario_id = ?
-- name: spec-performance.threadGroup.list
select id, name, num_threads as "numThreads", ramp_up_sec as "rampUpSec", duration_sec as "durationSec", selected, order_index as "orderIndex" from perf_thread_group where scenario_id = ? order by order_index
-- name: spec-performance.threadGroup.listScoped
select g.id, g.name, g.num_threads as "numThreads", g.ramp_up_sec as "rampUpSec", g.duration_sec as "durationSec", g.selected, g.order_index as "orderIndex" from perf_thread_group g join perf_scenario s on s.id = g.scenario_id where g.scenario_id = ? and s.project_id = ? and s.work_type = ? order by g.order_index
-- name: spec-performance.threadGroup.idNameScoped
select g.id, g.name from perf_thread_group g join perf_scenario s on s.id = g.scenario_id where g.scenario_id = ? and s.project_id = ? and s.work_type = ?
-- name: spec-performance.threadGroup.updateSelected
update perf_thread_group set selected = ? where id = ?
-- name: spec-performance.threadGroup.delete
delete from perf_thread_group where scenario_id = ?

-- name: spec-performance.threadGroup.deleteOne
-- 删**一个**测试单元（S-217：手工定义的单元要能删；上面那条是「整场景清空」，两者别混）。
delete from perf_thread_group where id = ?

-- name: spec-performance.threadGroup.updateFields
-- 改测试单元的**字段**（名字 / 线程数 / 加载时长 / 持续时间），**不动 selected**——
-- 勾选态（「参与压测」）由 `threadGroup.updateSelected` 按名单管，两件事混在一起会互相覆盖。
update perf_thread_group set name = ?, num_threads = ?, ramp_up_sec = ?, duration_sec = ? where id = ?
-- name: spec-performance.threadGroup.insert
insert into perf_thread_group (scenario_id, name, num_threads, ramp_up_sec, duration_sec, selected, order_index) values (?, ?, ?, ?, ?, ?, ?)

-- name: spec-performance.groupPressure.listAll
select * from perf_group_pressure where scenario_id = ?
-- name: spec-performance.groupPressure.delete
delete from perf_group_pressure where scenario_id = ?
-- name: spec-performance.groupPressure.insert
insert into perf_group_pressure (scenario_id, group_name, users, mode, loops, duration_sec, ramp_up_sec, delay_sec, on_error, update_time) values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
-- name: spec-performance.groupPressureExt.delete
delete from perf_group_pressure_ext where scenario_id = ?
-- name: spec-performance.groupPressureExt.insert
insert into perf_group_pressure_ext (scenario_id, group_name, step_sec, rps_enabled, rps_limit, alloc_strategy) values (?, ?, ?, ?, ?, ?)
-- name: spec-performance.groupPressure.listWithExt
-- S-39（上游 P-23）：读侧**不再**按 g.selected 过滤——勾选态只影响前端显隐与执行取数（effective），
-- 配好的压力不因「取消勾选」而在配置页消失（保存了却读不回=配错无法核对）。selected 字段照常带回。
select g.name as "groupName", g.selected, coalesce(p.users, g.num_threads) as users, coalesce(p.mode, 'ITERATION') as mode, p.loops as loops, coalesce(p.duration_sec, g.duration_sec) as "durationSec", coalesce(p.ramp_up_sec, g.ramp_up_sec) as "rampUpSec", coalesce(p.delay_sec, 0) as "delaySec", coalesce(p.on_error, 'CONTINUE') as "onError", coalesce(x.step_sec, 0) as "stepSec", coalesce(x.rps_enabled, 0) as "rpsEnabled", x.rps_limit as "rpsLimit", coalesce(x.alloc_strategy, 'AUTO') as "allocStrategy" from perf_thread_group g join perf_scenario s on s.id = g.scenario_id left join perf_group_pressure p on p.scenario_id = g.scenario_id and p.group_name = g.name left join perf_group_pressure_ext x on x.scenario_id = g.scenario_id and x.group_name = g.name where g.scenario_id = ? and s.project_id = ? and s.work_type = ? order by g.order_index
-- name: spec-performance.groupPressure.effective
select g.name as "groupName", coalesce(p.users, g.num_threads) as users, coalesce(p.mode, 'ITERATION') as mode, p.loops as loops, coalesce(p.duration_sec, g.duration_sec) as "durationSec", coalesce(p.ramp_up_sec, g.ramp_up_sec) as "rampUpSec", coalesce(p.delay_sec, 0) as "delaySec", coalesce(p.on_error, 'CONTINUE') as "onError" from perf_thread_group g left join perf_group_pressure p on p.scenario_id = g.scenario_id and p.group_name = g.name where g.scenario_id = ? and g.selected = 1 order by g.order_index

-- name: spec-performance.execution.idExists
select id from perf_execution where id = ? and project_id = ? and work_type = ?
-- name: spec-performance.execution.idScenario
select id, scenario_id as "scenarioId", operator as "operatorName" from perf_execution where id = ? and project_id = ? and work_type = ?
-- name: spec-performance.execution.getRaw
select * from perf_execution where id = ? and project_id = ? and work_type = ?
-- name: spec-performance.execution.getForClaim
select e.id, e.project_id as "projectId", e.work_type as "workType", e.scenario_id as "scenarioId", e.users, e.duration_sec as "durationSec", coalesce(e.engine, s.engine) as engine, e.runtime as runtime, e.delay_sec as "delaySec", s.name as "scenarioName" from perf_execution e join perf_scenario s on s.id = e.scenario_id where e.id = ?
-- name: spec-performance.execution.getForProgress
select id, status, scenario_id as "scenarioId", project_id as "projectId", work_type as "workType" from perf_execution where id = ?
-- name: spec-performance.execution.getForStop
select e.id, e.scenario_id as "scenarioId", e.status, s.name as "scenarioName" from perf_execution e left join perf_scenario s on s.id = e.scenario_id where e.id = ? and e.project_id = ? and e.work_type = ?
-- name: spec-performance.execution.getReport
select e.id, e.scenario_id as "scenarioId", s.name as "scenarioName", e.users, e.duration_sec as "durationSec", e.status, e.note, e.operator, e.start_time as "startTime", e.end_time as "endTime", e.create_time as "createTime", e.node_id as "nodeId", e.node_name as "nodeName" from perf_execution e left join perf_scenario s on s.id = e.scenario_id where e.id = ? and e.project_id = ? and e.work_type = ?
-- name: spec-performance.execution.getSettings
-- S-192：执行记录详情「场景设置」用——**执行时的快照**（引擎/运行时/延时/并发 + 压力组），不是场景当前值
select id, scenario_id as "scenarioId", engine, runtime, delay_sec as "delaySec", users, duration_sec as "durationSec", status from perf_execution where id = ? and project_id = ? and work_type = ?
-- name: spec-performance.execution.getRepro
select scenario_id as "scenarioId", users, duration_sec as "durationSec", status, start_time as "startTime", end_time as "endTime", note from perf_execution where id = ? and project_id = ? and work_type = ?
-- name: spec-performance.execution.list
select e.id, e.scenario_id as "scenarioId", s.name as "scenarioName", e.plan_run_id as "planRunId", pl.name as "planName", coalesce(e.engine, s.engine) as engine, e.runtime as runtime, e.delay_sec as "delaySec", e.users, e.duration_sec as "durationSec", e.status, e.note, e.operator, e.start_time as "startTime", e.end_time as "endTime", e.create_time as "createTime", r.id as "reportId", r.total_samples as "totalSamples", r.error_rate as "errorRate", r.avg_rt as "avgRt", r.avg_tps as "avgTps", coalesce(c.state, 'PENDING') as conclusion, c.note as "conclusionNote", ei.iteration_id as "iterationId", i.name as "iterationName", n.progress_pct as "progressPct", n.progress_json as "progressJson", e.node_id as "nodeId", e.node_name as "nodeName", n.claimed_time as "claimedTime" from perf_execution e left join perf_scenario s on s.id = e.scenario_id left join perf_plan_run pr on pr.id = e.plan_run_id left join perf_plan pl on pl.id = pr.plan_id left join perf_report r on r.execution_id = e.id left join perf_execution_conclusion c on c.execution_id = e.id left join perf_execution_iteration ei on ei.execution_id = e.id left join sys_project_iteration i on i.id = ei.iteration_id left join perf_execution_node n on n.execution_id = e.id where e.project_id = ? and e.work_type = ? order by e.id desc limit 100
-- name: spec-performance.execution.candidates
-- S-133 P3：生效池 = 编排解析出的 e.pool_id（有则**覆盖**），否则场景的 pool_ref 集（无集则任意节点）。
-- 【P5/S-215】池读合并后的 ops_pool / ops_pool_node / ops_pool_sched（mode / max_concurrency 在
-- 调度扩展表，无行 = 默认 DIRECT / 0，用 coalesce 兜）。
select e.id as id, e.scenario_id as "scenarioId" from perf_execution e where e.status = 'PENDING' and ((e.pool_id is not null and exists (select 1 from ops_pool p join ops_pool_node pn on pn.pool_id = p.id left join ops_pool_sched s on s.pool_id = p.id where p.id = e.pool_id and p.is_deleted = 0 and pn.node_id = ? and (coalesce(s.mode, 'DIRECT') <> 'MASTER_SLAVE' or pn.role = 'CONTROLLER') and (coalesce(s.max_concurrency, 0) = 0 or (select count(*) from perf_execution e2 where e2.status = 'RUNNING' and e2.pool_id = p.id) < coalesce(s.max_concurrency, 0)))) or (e.pool_id is null and (not exists (select 1 from perf_scenario_pool_ref r join ops_pool p on p.id = r.pool_id and p.is_deleted = 0 where r.scenario_id = e.scenario_id) or exists (select 1 from perf_scenario_pool_ref r join ops_pool p on p.id = r.pool_id and p.is_deleted = 0 join ops_pool_node pn on pn.pool_id = p.id left join ops_pool_sched s on s.pool_id = p.id where r.scenario_id = e.scenario_id and pn.node_id = ? and (coalesce(s.mode, 'DIRECT') <> 'MASTER_SLAVE' or pn.role = 'CONTROLLER') and (coalesce(s.max_concurrency, 0) = 0 or (select count(*) from perf_execution e2 join perf_scenario_pool_ref r2 on r2.scenario_id = e2.scenario_id where r2.pool_id = p.id and e2.status = 'RUNNING') < coalesce(s.max_concurrency, 0)))))) order by e.create_time, e.id limit 20
-- name: spec-performance.execution.claim
update perf_execution set status = 'RUNNING', start_time = ? where id = ? and status = 'PENDING'
-- name: spec-performance.execution.setClaimNode
-- S-192：领取时把**执行机**落到执行行（id + 名字快照）——认领行回传即删，记录要能自证「谁跑的」
update perf_execution set node_id = ?, node_name = ? where id = ?
-- name: spec-performance.execution.stop
update perf_execution set status = 'STOPPED', end_time = ? where id = ?
-- name: spec-performance.execution.failRunning
update perf_execution set status = 'FAILED', end_time = ?, note = ? where id = ? and status = 'RUNNING'
-- name: spec-performance.execution.finish
update perf_execution set status = ?, end_time = ?, duration_sec = coalesce(?, duration_sec) where id = ?
-- name: spec-performance.execution.insert
insert into perf_execution (project_id, work_type, scenario_id, plan_run_id, engine, runtime, delay_sec, pool_id, users, duration_sec, status, note, operator, start_time, create_time) values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 'PENDING', ?, ?, ?, ?)

-- name: spec-performance.executionGroup.list
select group_name as "groupName", users, ramp_up_sec as "rampUpSec", duration_sec as "durationSec", mode, loops, delay_sec as "delaySec", on_error as "onError" from perf_execution_group where execution_id = ? order by id
-- name: spec-performance.executionGroup.listAll
select * from perf_execution_group where execution_id = ?
-- name: spec-performance.executionGroup.insert
insert into perf_execution_group (execution_id, group_name, users, ramp_up_sec, duration_sec, mode, loops, delay_sec, on_error) values (?, ?, ?, ?, ?, ?, ?, ?, ?)

-- name: spec-performance.executionOption.get
select parallel, on_error as "onError" from perf_execution_option where execution_id = ?
-- name: spec-performance.executionOption.getRaw
select * from perf_execution_option where execution_id = ?
-- name: spec-performance.executionOption.insert
insert into perf_execution_option (execution_id, parallel, on_error) values (?, ?, ?)

-- name: spec-performance.conclusion.update
update perf_execution_conclusion set state = ?, note = ?, operator = ?, update_time = ? where execution_id = ?
-- name: spec-performance.conclusion.insert
insert into perf_execution_conclusion (execution_id, state, note, operator, update_time) values (?, ?, ?, ?, ?)
-- name: spec-performance.conclusion.getRaw
select * from perf_execution_conclusion where execution_id = ?
-- name: spec-performance.conclusion.stateNote
select state, note from perf_execution_conclusion where execution_id = ?

-- name: spec-performance.executionIteration.delete
delete from perf_execution_iteration where execution_id = ?
-- name: spec-performance.executionIteration.update
update perf_execution_iteration set iteration_id = ?, update_time = ? where execution_id = ?
-- name: spec-performance.executionIteration.insert
insert into perf_execution_iteration (execution_id, iteration_id, update_time) values (?, ?, ?)

-- name: spec-performance.executionNode.insertClaim
insert into perf_execution_node (execution_id, node_id, claimed_time, progress_pct, updated) values (?, ?, ?, 0, ?)
-- name: spec-performance.executionNode.updateProgress
update perf_execution_node set progress_pct = ?, progress_json = ?, updated = ? where execution_id = ?
-- name: spec-performance.executionNode.getNode
select node_id as "nodeId" from perf_execution_node where execution_id = ?
-- name: spec-performance.executionNode.listByNode
select execution_id as "executionId" from perf_execution_node where node_id = ?
-- name: spec-performance.executionNode.delete
delete from perf_execution_node where execution_id = ?

-- name: spec-performance.report.get
select id, status, start_time as "startTime", end_time as "endTime", duration_ms as "durationMs", total_samples as "totalSamples", success_samples as "successSamples", fail_samples as "failSamples", error_rate as "errorRate", avg_rt as "avgRt", min_rt as "minRt", max_rt as "maxRt", median_rt as "medianRt", p90_rt as p90Rt, p95_rt as p95Rt, p99_rt as p99Rt, avg_tps as "avgTps", max_tps as "maxTps", sent_kb as "sentKb", received_kb as "receivedKb", update_time as "updateTime" from perf_report where execution_id = ?
-- name: spec-performance.report.errorRate
select error_rate as "errorRate", total_samples as "totalSamples" from perf_report where execution_id = ? order by id desc limit 1
-- name: spec-performance.report.repro
select id, scenario_name as "scenarioName", status, total_samples as total, fail_samples as fail, error_rate as "errorRate", avg_rt as "avgRt", p95_rt as p95Rt, avg_tps as "avgTps" from perf_report where execution_id = ?
-- name: spec-performance.report.latestAll
select * from perf_report where execution_id = ? order by id desc limit 1
-- name: spec-performance.report.idByExecution
select id from perf_report where execution_id = ?
-- name: spec-performance.report.insert
insert into perf_report (project_id, work_type, execution_id, scenario_id, scenario_name, status, start_time, end_time, duration_ms, total_samples, success_samples, fail_samples, error_rate, avg_rt, min_rt, max_rt, median_rt, p90_rt, p95_rt, p99_rt, avg_tps, max_tps, sent_kb, received_kb, create_time, update_time) values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
-- name: spec-performance.report.update
update perf_report set project_id = ?, work_type = ?, execution_id = ?, scenario_id = ?, scenario_name = ?, status = ?, start_time = ?, end_time = ?, duration_ms = ?, total_samples = ?, success_samples = ?, fail_samples = ?, error_rate = ?, avg_rt = ?, min_rt = ?, max_rt = ?, median_rt = ?, p90_rt = ?, p95_rt = ?, p99_rt = ?, avg_tps = ?, max_tps = ?, sent_kb = ?, received_kb = ?, update_time = ? where id = ?

-- name: spec-performance.reportSampler.list
select id, label, samples, failures, error_rate as "errorRate", avg_rt as "avgRt", min_rt as "minRt", max_rt as "maxRt", median_rt as "medianRt", p90_rt as p90Rt, p95_rt as p95Rt, p99_rt as p99Rt, avg_tps as "avgTps" from perf_report_sampler where report_id = ? order by samples desc, id
-- name: spec-performance.reportSampler.listForDoc
select label, samples, failures, avg_rt as "avgRt", p95_rt as p95Rt, avg_tps as "avgTps" from perf_report_sampler where report_id = ? order by avg_rt desc
-- name: spec-performance.reportSampler.slowTop
select label, avg_rt as "avgRt", max_rt as "maxRt", error_rate as "errorRate", failures from perf_report_sampler where report_id = ? order by avg_rt desc limit 3
-- name: spec-performance.reportSampler.deleteByReport
delete from perf_report_sampler where report_id = ?
-- name: spec-performance.reportSampler.insert
insert into perf_report_sampler (report_id, label, samples, failures, error_rate, avg_rt, min_rt, max_rt, median_rt, p90_rt, p95_rt, p99_rt, avg_tps) values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)

-- name: spec-performance.reportError.list
select id, sampler, error_type as "errorType", message, count, first_time as "firstTime", last_time as "lastTime" from perf_report_error where report_id = ? order by count desc, id
-- name: spec-performance.reportError.listForDoc
select sampler, error_type as "errorType", message, count from perf_report_error where report_id = ? order by count desc
-- name: spec-performance.reportError.reproTop
select sampler, error_type as "errorType", message, count, first_time as "firstTime", last_time as "lastTime" from perf_report_error where report_id = ? order by count desc limit 5
-- name: spec-performance.reportError.topOne
select sampler, error_type as "errorType", message, count from perf_report_error where report_id = ? order by count desc limit 1
-- name: spec-performance.reportError.deleteByReport
delete from perf_report_error where report_id = ?
-- name: spec-performance.reportError.insert
insert into perf_report_error (report_id, sampler, error_type, message, count, first_time, last_time) values (?, ?, ?, ?, ?, ?, ?)

-- name: spec-performance.reportLog.list
select id, t, sampler, level, message from perf_report_log where report_id = ? order by id limit 1000
-- name: spec-performance.reportLog.deleteByReport
delete from perf_report_log where report_id = ?
-- name: spec-performance.reportLog.insert
insert into perf_report_log (report_id, t, sampler, level, message) values (?, ?, ?, ?, ?)

-- name: spec-performance.reportSeries.list
select t, tps, rt, users, errors, bucket_ms as "bucketMs" from perf_report_series where report_id = ? order by t
-- name: spec-performance.reportSeries.deleteByReport
delete from perf_report_series where report_id = ?
-- name: spec-performance.reportSeries.insert
insert into perf_report_series (report_id, t, tps, rt, users, errors, bucket_ms) values (?, ?, ?, ?, ?, ?, ?)

-- name: spec-performance.reportDoc.get
select format, content, update_time as "updateTime" from perf_report_doc where execution_id = ?
-- name: spec-performance.reportDoc.update
update perf_report_doc set format = ?, content = ?, update_time = ? where execution_id = ?
-- name: spec-performance.reportDoc.insert
insert into perf_report_doc (execution_id, format, content, create_time, update_time) values (?, ?, ?, ?, ?)

-- name: spec-performance.tuningReport.get
select content, update_time as "updateTime" from perf_tuning_report where execution_id = ?
-- name: spec-performance.tuningReport.update
update perf_tuning_report set content = ?, update_time = ? where execution_id = ?
-- name: spec-performance.tuningReport.insert
insert into perf_tuning_report (execution_id, content, create_time, update_time) values (?, ?, ?, ?)

-- name: spec-performance.reportTemplate.latestBody
select body from perf_report_template where scope = ? order by id desc limit 1
-- name: spec-performance.reportTemplate.listAll
select id, name, scope, body, format, update_time as "updateTime" from perf_report_template order by id desc
-- name: spec-performance.reportTemplate.listByScope
select id, name, scope, body, format, update_time as "updateTime" from perf_report_template where scope = ? order by id desc
-- name: spec-performance.reportTemplate.delete
delete from perf_report_template where id = ?
-- name: spec-performance.reportTemplate.update
update perf_report_template set name = ?, scope = ?, body = ?, format = ?, update_time = ? where id = ?
-- name: spec-performance.reportTemplate.insert
insert into perf_report_template (name, scope, body, format, create_time, update_time) values (?, ?, ?, ?, ?, ?)

-- name: spec-performance.plan.idExists
select id from perf_plan where id = ? and project_id = ? and work_type = ?
-- name: spec-performance.plan.getIdName
select id, name, trigger_type as "triggerType" from perf_plan where id = ? and project_id = ? and work_type = ?
-- name: spec-performance.plan.detail
select id, name, description, purpose as purpose, trigger_type as "triggerType", cron_expression as "cronExpression", scheduled_at as "scheduledAt", status, creator, create_time as "createTime" from perf_plan where id = ? and project_id = ? and work_type = ?
-- name: spec-performance.plan.list
select p.id, p.name, p.description, p.purpose as purpose, p.trigger_type as "triggerType", p.cron_expression as "cronExpression", p.scheduled_at as "scheduledAt", p.status, p.creator, p.create_time as "createTime", (select count(*) from perf_orch_scene o where o.plan_id = p.id) as "sceneCount" from perf_plan p where p.project_id = ? and p.work_type = ? order by p.id desc
-- name: spec-performance.plan.insert
insert into perf_plan (project_id, work_type, name, description, purpose, trigger_type, cron_expression, scheduled_at, status, creator, create_time, update_time) values (?, ?, ?, ?, ?, ?, ?, ?, 'DRAFT', ?, ?, ?)
-- name: spec-performance.plan.update
update perf_plan set name = ?, description = ?, purpose = ?, trigger_type = ?, cron_expression = ?, scheduled_at = ?, update_time = ? where id = ?
-- name: spec-performance.plan.updateStatus
update perf_plan set status = ?, update_time = ? where id = ?
-- name: spec-performance.plan.delete
delete from perf_plan where id = ?

-- ===== 测试**场景**（S-160：独立实体，可被多个编排引用）=====

-- name: spec-performance.scene.list
select g.id, g.name, g.description, g.script_parallel as "scriptParallel", g.engine, g.runtime, g.pool_id as "poolId", g.monitor_node_id as "monitorNodeId", g.delay_sec as "delaySec", g.creator, g.create_time as "createTime", g.update_time as "updateTime", (select count(*) from perf_plan_step s where s.group_id = g.id) as "scriptCount" from perf_plan_group g where g.project_id = ? and g.work_type = ? order by g.id desc
-- name: spec-performance.scene.idExists
select id from perf_plan_group where id = ? and project_id = ? and work_type = ?
-- name: spec-performance.scene.detail
select id, name, description, script_parallel as "scriptParallel", engine, runtime, pool_id as "poolId", monitor_node_id as "monitorNodeId", delay_sec as "delaySec", creator, create_time as "createTime", update_time as "updateTime" from perf_plan_group where id = ?
-- name: spec-performance.scene.insert
insert into perf_plan_group (project_id, work_type, name, description, script_parallel, engine, runtime, pool_id, delay_sec, creator, create_time, update_time) values (?, ?, ?, ?, 0, null, null, null, 0, ?, ?, ?)
-- name: spec-performance.scene.update
update perf_plan_group set name = ?, description = ?, script_parallel = ?, engine = ?, runtime = ?, pool_id = ?, monitor_node_id = ?, delay_sec = ?, update_time = ? where id = ?
-- name: spec-performance.scene.delete
delete from perf_plan_group where id = ?
-- name: spec-performance.scene.refCount
-- S-160：被编排引用则**禁删**（引用处提示「被哪些编排用着」）
select count(*) as c from perf_orch_scene where group_id = ?

-- 场景内的**脚本行**
-- name: spec-performance.sceneScript.list
select s.id, s.order_index as "orderIndex", s.scenario_id as "scenarioId", sc.name as "scenarioName", s.engine, s.runtime, s.pool_id as "poolId", s.delay_sec as "delaySec", s.parallel, s.wait_sec as "waitSec" from perf_plan_step s left join perf_scenario sc on sc.id = s.scenario_id where s.group_id = ? order by s.order_index
-- name: spec-performance.sceneScript.insert
insert into perf_plan_step (order_index, scenario_id, group_id, engine, runtime, pool_id, delay_sec, parallel, wait_sec) values (?, ?, ?, ?, ?, ?, ?, ?, ?)
-- name: spec-performance.sceneScript.deleteByScene
delete from perf_plan_step where group_id = ?
-- name: spec-performance.sceneScript.scriptsForRun
select id, scenario_id as "scenarioId", engine, runtime, pool_id as "poolId", delay_sec as "delaySec" from perf_plan_step where group_id = ? order by order_index

-- ===== 编排 → 场景的**引用**（S-160）=====

-- name: spec-performance.orchScene.list
select o.id, o.group_id as "sceneId", g.name as "sceneName", o.order_index as "orderIndex", o.mode, o.wait_sec as "waitSec", (select count(*) from perf_plan_step s where s.group_id = o.group_id) as "scriptCount" from perf_orch_scene o left join perf_plan_group g on g.id = o.group_id where o.plan_id = ? order by o.order_index
-- name: spec-performance.orchScene.insert
insert into perf_orch_scene (plan_id, group_id, order_index, mode, wait_sec) values (?, ?, ?, ?, ?)
-- name: spec-performance.orchScene.deleteByPlan
delete from perf_orch_scene where plan_id = ?
-- name: spec-performance.orchScene.parallelCount
select count(*) as c from perf_orch_scene where plan_id = ? and mode = 'PARALLEL'
-- name: spec-performance.orchScene.scriptParallelCount
-- S-142 P2：场景**内脚本**并行 → 需多引擎并发（V2-1），未就位前显式拒绝
select count(*) as c from perf_orch_scene o join perf_plan_group g on g.id = o.group_id where o.plan_id = ? and g.script_parallel = 1
-- name: spec-performance.orchScene.scenesForRun
select o.order_index as "orderIndex", o.group_id as "sceneId", o.mode, o.wait_sec as "waitSec", g.name as "sceneName", g.engine, g.runtime, g.pool_id as "poolId", g.delay_sec as "delaySec" from perf_orch_scene o join perf_plan_group g on g.id = o.group_id where o.plan_id = ? order by o.order_index

-- name: spec-performance.planStepGroup.listWithWait
select id, group_name as "groupName", engine, users, mode, loops, duration_sec as "durationSec", ramp_up_sec as "rampUpSec", delay_sec as "delaySec", wait_sec as "waitSec", on_error as "onError" from perf_plan_step_group where step_id = ? order by order_index
-- name: spec-performance.planStepGroup.list
select group_name as "groupName", engine, users, mode, loops, duration_sec as "durationSec", ramp_up_sec as "rampUpSec", delay_sec as "delaySec", on_error as "onError" from perf_plan_step_group where step_id = ? order by order_index
-- name: spec-performance.planStepGroup.insert
insert into perf_plan_step_group (step_id, order_index, group_name, engine, users, mode, loops, duration_sec, ramp_up_sec, delay_sec, wait_sec, on_error) values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
-- name: spec-performance.planStepGroup.deleteByScene
delete from perf_plan_step_group where step_id in (select id from perf_plan_step where group_id = ?)

-- name: spec-performance.planRun.list
select r.id, r.trigger_type as "triggerType", r.status, r.operator, r.start_time as "startTime", r.create_time as "createTime" from perf_plan_run r join perf_plan p on p.id = r.plan_id where r.plan_id = ? and p.project_id = ? and p.work_type = ? order by r.id desc limit 50
-- name: spec-performance.planRun.insert
insert into perf_plan_run (plan_id, trigger_type, status, operator, start_time, create_time) values (?, ?, 'PENDING', ?, ?, ?)
-- name: spec-performance.planRun.delete
delete from perf_plan_run where plan_id = ?
-- planRun 收敛（S-309 W4：执行回传后检查同 run 是否全部终结，终结则把 run 置为最终态）
-- name: spec-performance.planRun.pendingCount
select count(*) as "c" from perf_execution where plan_run_id = ? and status = 'PENDING'
-- name: spec-performance.planRun.failureCount
select count(*) as "c" from perf_execution where plan_run_id = ? and status = 'FAILED'
-- name: spec-performance.planRun.converge
update perf_plan_run set status = ? where id = ? and status = 'PENDING'
-- name: spec-performance.execution.planRunId
select plan_run_id as "planRunId" from perf_execution where id = ?
-- ===== 监控拓扑（S-198：多级树，取代扁平 perf_monitor / monitor_group）=====
-- name: spec-performance.monitorTopology.list
select id, parent_id as "parentId", kind, name, description, order_index as "orderIndex", ip, port, method, metric_url as "metricUrl", log_path as "logPath", last_probe as "lastProbe" from perf_monitor_topology where project_id = ? and work_type = ? order by parent_id, order_index, id
-- name: spec-performance.monitorTopology.get
select id, parent_id as "parentId", kind, name from perf_monitor_topology where id = ? and project_id = ? and work_type = ?
-- name: spec-performance.monitorTopology.insert
insert into perf_monitor_topology (project_id, work_type, parent_id, kind, name, description, order_index, ip, port, method, metric_url, log_path, create_time, update_time) values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
-- name: spec-performance.monitorTopology.countNameUnderParent
-- 同父节点下同名查重（S-173）：excludeId 排除自己（新建传 0）。parent_id 非空这一档，DB 唯一键双保险。
select count(1) as c from perf_monitor_topology
 where project_id = ? and work_type = ? and parent_id = ? and name = ? and id <> ?
-- name: spec-performance.monitorTopology.countNameAtRoot
-- 顶层（parent_id 为空）同名查重（S-173）：唯一索引不约束 NULL，只能靠这一档兜。
select count(1) as c from perf_monitor_topology
 where project_id = ? and work_type = ? and parent_id is null and name = ? and id <> ?
-- name: spec-performance.monitorTopology.update
update perf_monitor_topology set parent_id = ?, kind = ?, name = ?, description = ?, order_index = ?, ip = ?, port = ?, method = ?, metric_url = ?, log_path = ?, update_time = ? where id = ? and project_id = ? and work_type = ?
-- name: spec-performance.monitorTopology.delete
delete from perf_monitor_topology where id = ? and project_id = ? and work_type = ?
-- name: spec-performance.monitorTopology.childCount
-- 删节点前查：尚有子节点则禁删（不可逆动作要挡）。**单独一条**（非 delete 的子查询），不撞 MySQL 1093
select count(*) as c from perf_monitor_topology where parent_id = ?
-- name: spec-performance.monitorTopology.refCount
-- 删节点前查：被场景绑定则禁删
select count(*) as c from perf_plan_group where monitor_node_id = ?

-- 【P5/S-215 池合并】池的结构资产归 ops（ops_pool / ops_pool_node / ops_pool_sched），
-- perf 只读（消费方按 key 读属主表）；池 CRUD 在 OpsPoolHandler。域匹配用
-- concat 包逗号做**整词匹配**（'PERF' 不误伤 'NOTPERF'；禁用 ||，concat 两方言都有）。
-- name: spec-performance.pool.globalIdExists
select id from ops_pool where id = ? and scope = 'PLATFORM' and is_deleted = 0 and (domains is null or domains = '' or concat(',', domains, ',') like '%,PERF,%')
-- name: spec-performance.pool.idExists
select id from ops_pool where id = ? and scope = 'TYPE' and project_id = ? and work_type = ? and is_deleted = 0 and (domains is null or domains = '' or concat(',', domains, ',') like '%,PERF,%')
-- name: spec-performance.pool.nameMode
select p.name, s.mode from ops_pool p left join ops_pool_sched s on s.pool_id = p.id where p.id = ? and p.is_deleted = 0

-- name: spec-performance.poolNode.eligible
-- S-309 R2：成员节点=Machine 资源（R2 起建池即用资源 id；迁移期不做重映射）——status 原文给 handler 解
select pn.node_id as "nodeId", pn.role as role,
       r.status as "statusJson", r.name as "machineName"
  from ops_pool_node pn
  left join ops_resource r on r.kind = 'Machine' and r.id = pn.node_id
 where pn.pool_id = ? order by pn.node_id

-- name: spec-performance.poolRef.poolOf
select p.id as id, coalesce(s.strategy, 'LEAST_BUSY') as strategy, coalesce(s.mode, 'DIRECT') as mode from perf_scenario_pool_ref r join ops_pool p on p.id = r.pool_id and p.is_deleted = 0 left join ops_pool_sched s on s.pool_id = p.id where r.scenario_id = ?
-- name: spec-performance.poolRef.poolId
select pool_id as "poolId" from perf_scenario_pool_ref where scenario_id = ?
-- name: spec-performance.poolRef.insert
insert into perf_scenario_pool_ref (scenario_id, pool_id) values (?, ?)
-- name: spec-performance.poolRef.deleteByPool
delete from perf_scenario_pool_ref where pool_id = ?
-- name: spec-performance.poolRef.deleteByScenario
delete from perf_scenario_pool_ref where scenario_id = ?
-- name: spec-performance.poolRef.usagesByPool
-- 【S-234 P6 池侧】「谁在用这个池」：场景绑定反查（ops 删池前的引用保护读这条）。
select s.name as name, s.project_id as "projectId" from perf_scenario_pool_ref r join perf_scenario s on s.id = r.scenario_id where r.pool_id = ?

-- name: spec-performance.poolCursor.get
select last_node_id as "lastNodeId" from perf_pool_cursor where pool_id = ?
-- name: spec-performance.poolCursor.update
update perf_pool_cursor set last_node_id = ?, update_time = ? where pool_id = ?
-- name: spec-performance.poolCursor.insert
insert into perf_pool_cursor (pool_id, last_node_id, update_time) values (?, ?, ?)

-- name: spec-performance.runExt.get
select pool, auto_stop as "autoStop", delay_sec as "delaySec" from perf_scenario_run_ext where scenario_id = ?
-- name: spec-performance.runExt.update
update perf_scenario_run_ext set pool = ?, auto_stop = ?, delay_sec = ? where scenario_id = ?
-- name: spec-performance.runExt.insert
insert into perf_scenario_run_ext (scenario_id, pool, auto_stop, delay_sec) values (?, ?, ?, ?)

-- name: spec-performance.scriptCheck.list
select item_key as "itemKey", satisfied, note from perf_script_check where scenario_id = ?
-- name: spec-performance.scriptCheck.update
update perf_script_check set satisfied = ?, note = ?, reviewer = ?, update_time = ? where scenario_id = ? and item_key = ?
-- name: spec-performance.scriptCheck.insert
insert into perf_script_check (scenario_id, item_key, satisfied, note, reviewer, update_time) values (?, ?, ?, ?, ?, ?)

-- ===== 首页数据看板（原生报表小组件；插件清单的 dashboard 段按 key 引用）=====
-- `days` 型语句用 `?` 接「近 N 天」的截止日期（调用方算好传入，避开方言 now() 差异）。

-- name: spec-performance.dashboard.scenarioCount
select '性能场景' as label, count(*) as `value` from perf_scenario where is_deleted = 0
-- name: spec-performance.dashboard.execOverview
with t as (select status from perf_execution where create_time >= ?) select '近 7 天执行' as label, count(*) as `value` from t union all select '成功', coalesce(sum(case when status = 'DONE' then 1 else 0 end), 0) from t union all select '失败', coalesce(sum(case when status = 'FAILED' then 1 else 0 end), 0) from t
-- name: spec-performance.dashboard.execByType
select date(create_time) as x, count(*) as y, work_type as series from perf_execution where create_time >= ? group by date(create_time), work_type order by date(create_time)
-- name: spec-performance.dashboard.passRate
select date(end_time) as x, avg(1 - error_rate) * 100 as y from perf_report where end_time >= ? and error_rate is not null group by date(end_time) order by date(end_time)
-- name: spec-performance.dashboard.rtTrend
with t as (select end_time, avg_rt, p95_rt from perf_report where end_time >= ?) select date(end_time) as x, avg(avg_rt) as y, 'avg' as series from t group by date(end_time) union all select date(end_time), avg(p95_rt), 'p95' from t group by date(end_time) order by 1
-- name: spec-performance.dashboard.recentFailures
select id, scenario_id as "scenarioId", operator, end_time as "endTime" from perf_execution where status = 'FAILED' order by end_time desc limit 20

-- ===== 项目看板（S-143 P3）：`?` 是当前项目 id =====

-- name: spec-performance.projectDashboard.scenarioCount
select '性能场景' as label, count(*) as `value` from perf_scenario where project_id = ? and is_deleted = 0
-- name: spec-performance.projectDashboard.execByStatus
select case status when 'PENDING' then '待执行' when 'RUNNING' then '执行中' when 'DONE' then '已完成' when 'FAILED' then '失败' else status end as label, count(*) as `value` from perf_execution where project_id = ? group by status order by `value` desc

-- ===== 压测引擎清单（平台级，S-222）=====
-- **引擎类型**（jmeter / k6 / gatling / locust / 自定义）：跑脚本用**哪种**压测工具。
-- 此前是 `sys_config` 的 `perf.engines` 一串文本——改配置即生效，但**不能增删改**。
-- S-222 数据化成表；配置键**降级为幂等种子**（表里没有内置四引擎时按它补种）。
-- name: spec-performance.engineCatalog.list
select id, code, name, script_format as "scriptFormat", language, extension, unit_name as "unitName",
       capabilities, description, builtin, sort_order as "sortOrder",
       create_time as "createTime", update_time as "updateTime"
from perf_engine where is_deleted = 0 order by sort_order, code
-- name: spec-performance.engineCatalog.get
select id, code, name, script_format as "scriptFormat", language, extension, unit_name as "unitName",
       capabilities, description, builtin, sort_order as "sortOrder",
       create_time as "createTime", update_time as "updateTime"
from perf_engine where id = ? and is_deleted = 0
-- 查重：同 code 已存在（未删）→ 1005。excludeId 给编辑时排除自己。
-- name: spec-performance.engineCatalog.countCode
select id from perf_engine where code = ? and is_deleted = 0 and id <> ?
-- **按 code 查存在**（S-234 P0）：场景保存时校验它填的 engine 是个真引擎。
-- 此前 `perf_scenario.engine` 是**自由文本**：填错不报错，一路带到执行机才炸
-- （`PerfSupport.engineScriptFormat` 查不到就回落 "jmx"）⇒ 拿 JMeter 去跑非 JMX 脚本。
-- name: spec-performance.engineCatalog.codeExists
select id from perf_engine where code = ? and is_deleted = 0
-- 删之前查：这个引擎下还有几个安装包——有就不许删（否则那些包变成没归属的孤儿）。
-- name: spec-performance.engineCatalog.countPacks
select count(1) as c from perf_engine_pack where engine_code = ?
-- name: spec-performance.engineCatalog.insert
insert into perf_engine (code, name, script_format, language, extension, unit_name, capabilities,
                          description, builtin, sort_order, create_time, update_time, is_deleted)
values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 0)
-- name: spec-performance.engineCatalog.update
update perf_engine set name = ?, script_format = ?, language = ?, extension = ?, unit_name = ?, capabilities = ?,
       description = ?, sort_order = ?, update_time = ? where id = ? and is_deleted = 0
-- **软删**（同设备类型的口径）：行留着（历史可追），但不再出现在清单里。
-- name: spec-performance.engineCatalog.delete
update perf_engine set is_deleted = 1, update_time = ? where id = ? and is_deleted = 0

-- ===== 执行引擎安装包（平台级）=====
-- 注意与既有的 `spec-performance.engine.*` **不是一回事**：那组读写的是一张**场景级**表
-- `perf_scenario_engine`（某场景选用哪个 JMeter/JDK 版本）。这里管的是**平台上可用的安装包**
-- （表 `perf_engine_pack`）。名字差了 Pack 两个字，别混。
--
-- **S-222：`kind` 废掉，改 `engine_code`**——「JMeter / JDK」不是两个**引擎**：
-- JMeter 是一个引擎，JDK 是它的运行时依赖。「这个包属于哪个引擎」由 engine_code 表达。
-- name: spec-performance.enginePack.list
select id, engine_code as "engineCode", version, filename, artifact_id as "artifactId",
       size_bytes as "sizeBytes", sha256, uploader, download_token as "downloadToken",
       create_time as "createTime"
from perf_engine_pack order by engine_code, version
-- name: spec-performance.enginePack.byId
select id, engine_code as "engineCode", version, filename, artifact_id as "artifactId", store_key as "storeKey",
       size_bytes as "sizeBytes", sha256, download_token as "downloadToken"
from perf_engine_pack where id = ?
-- name: spec-performance.enginePack.countVersion
select count(1) as c from perf_engine_pack where engine_code = ? and version = ?
-- **删之前查引用（S-234 P0）**：这个包被哪些场景选用了？
--
-- 场景侧两列都指 `perf_engine_pack.id`（`jmeter_pack_id` / `jdk_pack_id`，
-- 见表 `perf_scenario_engine`）。**计数含两张表**——一个包可能既被当引擎包又被当 JDK 包选中。
--
-- ⚠️ 场景表**没有软删列**：软删的是 `perf_scenario`（脚本），而 `perf_scenario_engine` 随场景走、
-- 场景软删时**不清这一行**（见 `perf_scenario_engine` 的建表注释）。故这里按「行还在」计数——
-- 宁可多拦一次（用户删了那个包再删场景即可），也不放过一个真引用。
-- name: spec-performance.enginePack.countScenes
select (select count(1) from perf_scenario_engine where jmeter_pack_id = ?)
     + (select count(1) from perf_scenario_engine where jdk_pack_id = ?) as c
-- name: spec-performance.enginePack.insert
insert into perf_engine_pack (engine_code, version, filename, artifact_id, store_key, size_bytes, sha256,
                              uploader, download_token, create_time)
values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
-- name: spec-performance.enginePack.delete
delete from perf_engine_pack where id = ?
-- **按引擎取包**（S-222：引擎清单页点「查看安装包」→ 跳到安装包页并按它过滤）。
-- name: spec-performance.enginePack.byEngine
select id, engine_code as "engineCode", version, filename, artifact_id as "artifactId",
       size_bytes as "sizeBytes", sha256, uploader, create_time as "createTime"
from perf_engine_pack where engine_code = ? order by version


-- ============================================================
-- S-306 引擎管理通用化（39 册 §三）：**新前缀** `engine.registry.*` / `engine.pack.*`——
-- 旧 `engineCatalog.*` / `enginePack.*` 与场景级 `engine.*` 只差一个词，撞过 key（33 册教训），
-- 新 key 独立前缀防重演。旧语句块迁移期保留（读旧表快照，无人调用）。
-- domain_code 口径：清单按域过滤；传 NULL＝全域（兼容旧调用），性能域读者（PerfSupport 等）传 'PERF'。
-- ============================================================

-- name: spec-performance.engine.registry.list
select id, domain_code as "domainCode", code, name, kind, script_format as "scriptFormat", language, extension,
       unit_name as "unitName", capabilities, description, builtin, pack_detect as "packDetect",
       sort_order as "sortOrder", create_time as "createTime", update_time as "updateTime"
from engine_registry where is_deleted = 0 and (? is null or domain_code = ?)
order by sort_order, code

-- name: spec-performance.engine.registry.get
select id, domain_code as "domainCode", code, name, kind, script_format as "scriptFormat", language, extension,
       unit_name as "unitName", capabilities, description, builtin, pack_detect as "packDetect",
       sort_order as "sortOrder", create_time as "createTime", update_time as "updateTime"
from engine_registry where id = ? and is_deleted = 0

-- name: spec-performance.engine.registry.byCode
-- 上传识别（件③）按（域, code）取引擎行读 pack_detect
select id, domain_code as "domainCode", code, name, kind, script_format as "scriptFormat", language, extension,
       unit_name as "unitName", capabilities, description, builtin, pack_detect as "packDetect",
       sort_order as "sortOrder", create_time as "createTime", update_time as "updateTime"
from engine_registry where domain_code = ? and code = ? and is_deleted = 0

-- name: spec-performance.engine.registry.existsCode
select id from engine_registry where domain_code = ? and code = ? and is_deleted = 0

-- 查重：同域同 code 已存在（未删）→ 1005。excludeId 给编辑时排除自己。
-- name: spec-performance.engine.registry.countCode
select id from engine_registry where domain_code = ? and code = ? and is_deleted = 0 and id <> ?

-- 删之前查：这个引擎名下还有几个安装包——有就不许删（否则那些包变成没归属的孤儿）。
-- name: spec-performance.engine.registry.countPacks
select count(1) as c from engine_pack where domain_code = ? and engine_code = ?

-- name: spec-performance.engine.registry.insert
insert into engine_registry (domain_code, code, name, kind, script_format, language, extension, unit_name,
                             capabilities, description, builtin, sort_order, create_time, update_time, is_deleted)
values (?, ?, ?, ?, ?, ?, ?, ?, coalesce(?, ''), ?, ?, ?, ?, ?, 0)

-- name: spec-performance.engine.registry.update
update engine_registry set name = ?, script_format = ?, language = ?, extension = ?, unit_name = ?,
       capabilities = coalesce(?, ''), description = ?, sort_order = ?, update_time = ?
where id = ? and is_deleted = 0

-- **软删**（同设备类型的口径）：行留着（历史可追），但不再出现在清单里。
-- name: spec-performance.engine.registry.delete
update engine_registry set is_deleted = 1, update_time = ? where id = ? and is_deleted = 0

-- name: spec-performance.engine.pack.list
select id, domain_code as "domainCode", engine_code as "engineCode", version, filename, artifact_id as "artifactId",
       size_bytes as "sizeBytes", sha256, os, arch, uploader, download_token as "downloadToken",
       create_time as "createTime"
from engine_pack where (? is null or domain_code = ?)
order by engine_code, version

-- name: spec-performance.engine.pack.byToken
-- anonymous download (31-jue #2: pack carries its own token; target curls without login)
-- S-317：store_key 要带 "storeKey" 别名（与 pack.get 同形）——handler 按驼峰键取，
-- 裸列名回 "store_key"，row.get("storeKey") 恒为 null ⇒ 匿名下载口永远「文件不存在」。
select id, engine_code, version, filename, store_key as "storeKey", download_token from engine_pack
 where download_token = ? limit 1

-- name: spec-performance.engine.pack.get
select id, domain_code as "domainCode", engine_code as "engineCode", version, filename, artifact_id as "artifactId",
       store_key as "storeKey", size_bytes as "sizeBytes", sha256, os, arch, download_token as "downloadToken"
from engine_pack where id = ?

-- 同域同引擎同版本只留一条：重复上传即报冲突（1005），而不是悄悄堆两份。
-- name: spec-performance.engine.pack.existsPack
select count(1) as c from engine_pack where domain_code = ? and engine_code = ? and version = ?

-- name: spec-performance.engine.pack.insert
insert into engine_pack (domain_code, engine_code, version, filename, artifact_id, store_key, size_bytes,
                         sha256, os, arch, uploader, download_token, create_time, update_time)
values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)

-- name: spec-performance.engine.pack.delete
delete from engine_pack where id = ?

-- **删之前查引用（S-234 P0，语义沿用）**：这个包被哪些场景选用了？两个包列都算——
-- 一个包可能既被当引擎包又被当 JDK 包选中。场景表没有软删列，按「行还在」计数（宁可多拦）。
-- name: spec-performance.engine.pack.countScenes
select (select count(1) from perf_scenario_engine where jmeter_pack_id = ?)
     + (select count(1) from perf_scenario_engine where jdk_pack_id = ?) as c
-- ============================================================
-- S-109 需求调研表：调研项注册表（27 册 §3.3）——「项目 ∪ 平台」合并视图。
-- 项目覆盖行（project_id=本项）按 field_key 覆盖平台默认行（project_id=0）；
-- 平台默认项仅平台管理员可改（写权限分层，27 册 L226）。
-- ============================================================
-- name: spec-performance.surveyField.listMerged
-- 参数：projectId, projectId（项目覆盖存在性探针）
select f.* from perf_survey_field f
where f.is_deleted = 0 and (
  (f.project_id = ?)
  or (f.project_id = 0 and not exists (
      select 1 from perf_survey_field o
      where o.field_key = f.field_key and o.project_id = ? and o.is_deleted = 0))
)
order by f.section, f.order_index, f.id
-- name: spec-performance.surveyField.upsert
-- 项目覆盖写入：按 (project_id, field_key) 幂等更新（种子/人工覆盖共用）
update perf_survey_field set label = ?, section = ?, type = ?, options_json = ?, hint = ?,
       placeholder = ?, required = ?, order_index = ?, enabled = ?, update_time = ?
where project_id = ? and field_key = ? and is_deleted = 0
-- name: spec-performance.surveyField.insert
insert into perf_survey_field (project_id, field_key, label, section, type, options_json, hint,
       placeholder, required, order_index, enabled, is_deleted, create_time, update_time)
values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 0, ?, ?)
-- name: spec-performance.surveyField.delete
-- 软删（is_deleted=1）：历史值不静默清空
update perf_survey_field set is_deleted = 1, update_time = ? where id = ?
-- name: spec-performance.surveyField.countProject
-- 首开种子判定：项目侧（project_id=本项）已有项数
select count(*) as cnt from perf_survey_field where project_id = ? and is_deleted = 0

-- ============================================================
-- S-109 需求调研表：调研表 CRUD（27 册 §3.1/§3.2）。
-- ============================================================
-- name: spec-performance.survey.list
select id, name, target_system as "targetSystem", status, origin,
       create_time as "createTime", update_time as "updateTime"
from perf_survey where project_id = ? and is_deleted = 0 order by update_time desc
-- name: spec-performance.survey.insert
insert into perf_survey (project_id, work_type, name, target_system, status, origin, source_docs,
       is_deleted, create_time, update_time)
values (?, ?, ?, ?, 'DRAFT', 'MANUAL', NULL, 0, ?, ?)
-- name: spec-performance.survey.get
select id, project_id as "projectId", name, target_system as "targetSystem", status, origin,
       source_docs as "sourceDocs", create_time as "createTime", update_time as "updateTime"
from perf_survey where id = ? and project_id = ? and is_deleted = 0
-- name: spec-performance.survey.update
update perf_survey set name = ?, target_system = ?, status = ?, origin = ?, source_docs = ?, update_time = ?
where id = ? and project_id = ? and is_deleted = 0
-- name: spec-performance.survey.delete
update perf_survey set is_deleted = 1, update_time = ? where id = ? and project_id = ?
-- name: spec-performance.surveyItem.list
select field_key as "fieldKey", value_text as "valueText", origin, origin_ref as "originRef", confirmed
from perf_survey_item where survey_id = ? and is_deleted = 0 order by id
-- name: spec-performance.surveyItem.deleteBySurvey
-- 整片先清后写（与高级配置同风格；编辑页持有全量项集）
delete from perf_survey_item where survey_id = ?
-- name: spec-performance.surveyItem.insert
insert into perf_survey_item (survey_id, field_key, value_text, origin, origin_ref, confirmed, is_deleted, create_time, update_time)
values (?, ?, ?, ?, ?, ?, 0, ?, ?)
-- name: spec-performance.surveyRule.listEnabled
-- 载入启用的解析规则（项目 ∪ 平台共享 project_id=0，按 order_index）——SurveyParse 用
select id, match_kind, match_expr, target_field_key, extract, transform
from perf_survey_rule
where is_deleted = 0 and enabled = 1 and (project_id = ? or project_id = ?)
order by order_index, id
-- ============================================================
-- S-273 引擎组件化：组件语句——list（按引擎，含平台引擎）/ upsert（幂等覆盖）/
-- delete（软删，历史部署方案引用不清）。表 deploy_component（域泛化改名，
-- eefc6ac0；列暂沿 engine_code——domain_code+unit_code 列重塑待 33 册 §九 落规格）。
-- ============================================================
-- name: spec-performance.engineComponent.list
select id, engine_code as "engineCode", role_code as "roleCode", role_name as "roleName",
       is_execution as "isExecution", deploy_kind as "deployKind", requires, pack_refs as "packRefs",
       defaults_json as "defaultsJson", capabilities
  from deploy_component
 where is_deleted = 0 and (engine_code = ? or engine_code = '')
 order by is_execution desc, role_code;
-- name: spec-performance.engineComponent.upsert
update deploy_component
   set role_name = ?, is_execution = ?, deploy_kind = ?, requires = ?, pack_refs = ?,
       defaults_json = ?, capabilities = ?, is_deleted = 0
 where engine_code = ? and role_code = ?;
-- name: spec-performance.engineComponent.insert
insert into deploy_component
       (engine_code, role_code, role_name, is_execution, deploy_kind, requires, pack_refs, defaults_json, capabilities)
values (?, ?, ?, ?, ?, ?, ?, ?, ?);
-- name: spec-performance.engineComponent.delete
update deploy_component set is_deleted = 1 where engine_code = ? and role_code = ?;
-- name: spec-performance.engineComponent.listByUnit
-- 【休眠语句】S-273-P2 统一页专用——列重塑（§九.1）落地后换真身；现按现有列给同形安全版（拆 cc3a7bcd 地雷：引用不存在列+缺前缀）。
select id, engine_code as "engineCode", role_code as "roleCode", role_name as "roleName",
       is_execution as "isExecution", deploy_kind as "deployKind", requires, pack_refs as "packRefs",
       defaults_json as "defaultsJson", capabilities
  from deploy_component
 where is_deleted = 0 and (engine_code = ? or engine_code = '')
 order by is_execution desc, role_code;


-- name: spec-performance.node.updateStatus
update ops_resource set status = ?, modify_time = ? where kind = 'Machine' and id = ?
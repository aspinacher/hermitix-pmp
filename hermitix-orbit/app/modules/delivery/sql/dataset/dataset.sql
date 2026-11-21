-- name: dataset.list
select id, name, description, columns_json as "columnsJson", row_count as "rowCount", source, sanitize_applied as "sanitizeApplied", take_strategy as "takeStrategy", version, update_time as "updateTime" from dataset where project_id = ? and work_type = ? and is_deleted = 0 order by id desc
-- name: dataset.get
select id, name, description, columns_json as "columnsJson", row_count as "rowCount", file_key as "fileKey", source, sanitize_applied as "sanitizeApplied", take_strategy as "takeStrategy", version, state_rev as "stateRev", update_time as "updateTime" from dataset where id = ? and project_id = ? and work_type = ? and is_deleted = 0
-- name: dataset.existsNameExcl
select count(1) as c from dataset where project_id = ? and work_type = ? and name = ? and is_deleted = 0 and id <> ?
-- name: dataset.idExists
select id from dataset where id = ? and project_id = ? and work_type = ? and is_deleted = 0
-- name: dataset.existsName
select count(1) as c from dataset where project_id = ? and work_type = ? and name = ? and is_deleted = 0
-- name: dataset.insert
insert into dataset (project_id, work_type, name, description, columns_json, row_count, file_key, source, sanitize_applied, take_strategy, create_time, update_time) values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
-- name: dataset.update
update dataset set name = ?, description = ?, take_strategy = ?, update_time = ? where id = ? and is_deleted = 0
-- name: dataset.setImportMeta
-- 重导入 = 新版本：version 升版；index_json 清空（旧领用状态作废，全部行回 free）。
update dataset set columns_json = ?, row_count = ?, file_key = ?, sanitize_applied = ?, version = version + 1, index_json = NULL, update_time = ? where id = ?
-- name: dataset.softDelete
update dataset set is_deleted = 1, name = concat(name, '#deleted-', id), update_time = ? where id = ?
-- name: dataset.importSanitizeConfig
select config_value from sys_config where config_key = 'dataset.import.sanitize'
-- ── 领用 / 归还（16 册 §七 P1-3 / P1-4）──
-- **读快照**：CAS 循环每轮先读（states + rev + 行数 + 文件键 + 策略）。
-- name: dataset.claimRead
select index_json as "indexJson", state_rev as "stateRev", row_count as "rowCount", file_key as "fileKey", take_strategy as "takeStrategy" from dataset where id = ? and project_id = ? and work_type = ? and is_deleted = 0
-- **CAS 写回**：state_rev 对不上 = 并发 competitor 抢先 → 影响行数 0 → 重试。
-- name: dataset.statesCas
update dataset set index_json = ?, state_rev = state_rev + 1, update_time = ? where id = ? and state_rev = ?

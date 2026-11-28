-- 开放集成插件（M05 开放集成域）SQL 目录。
--
-- 处理器按 key 引用（ctx.sql("open.<key>")），**源码里不含任何 SQL 字面量**。
--
-- 命名口径：key 前缀 open.（域内短码，与前端路由 key 前缀一致）；列名与既有模块同风格（camelCase 语义列用 as "别名"）。
--
-- 片段类语句（update 的 set 子句）**不带尾随逗号**——处理器用 String.join(", ", sets) 拼接；
-- 基础语句与片段拼接时，前导 / 尾随空格是语义的一部分，原样保留。
-- **updateHead 行尾那个空格不可丢**：它把 "set" 与后续片段隔开，丢了会拼成 "setenabled = ?"。
-- （编辑器容易顺手去掉行尾空格，故这里显式留白；改本文件后务必跑一次测试验证拼接结果。）

-- ===== API 客户端密钥 =====

-- name: open.apiKey.list
select id, name, key_prefix as "keyPrefix", status, last_call_time as "lastUsedAt", create_time as "createTime", update_time as "updateTime" from m05_api_key order by id desc

-- name: open.apiKey.count
select count(1) as c from m05_api_key

-- name: open.apiKey.selectById
select id, name, key_prefix as "keyPrefix", status, last_call_time as "lastUsedAt", create_time as "createTime", update_time as "updateTime" from m05_api_key where id = ?

-- name: open.apiKey.countName
-- 同名查重：名称全局唯一（应用层查重把「重名」变成可读的 1005，而不是让唯一键冲突冒成 500）
select count(1) as c from m05_api_key where name = ?

-- name: open.apiKey.insert
-- 状态由参数给（active / deprecated / revoked 三态在同一句里切换，不写死在 SQL 里）
insert into m05_api_key (id, name, key_hash, key_prefix, status, create_time, update_time) values (?, ?, ?, ?, ?, ?, ?)

-- name: open.apiKey.updateStatus
-- 状态流转：吊销（revoked）/ 轮换出（deprecated）
update m05_api_key set status = ?, update_time = ? where id = ?

-- ===== Webhook 订阅 =====

-- name: open.webhook.list
select id, name, url, event_types as "events", secret_prefix as "secretPrefix", enabled, create_time as "createTime", update_time as "updateTime" from m05_webhook_subscription order by id desc

-- name: open.webhook.count
select count(1) as c from m05_webhook_subscription

-- name: open.webhook.selectById
select id, name, url, event_types as "events", secret_hash as "secretHash", secret_prefix as "secretPrefix", enabled, create_time as "createTime", update_time as "updateTime" from m05_webhook_subscription where id = ?

-- name: open.webhook.listEventTypesByUrl
-- 同一 URL 下其它订阅已占用的事件类型集合：用于「（事件类型, URL）唯一」的应用层校验
-- （事件类型是集合列，无法直接进复合唯一键，故逐集合比对）
select id, event_types as "events" from m05_webhook_subscription where url = ? and id <> ?

-- name: open.webhook.insert
insert into m05_webhook_subscription (id, name, url, event_types, event_key, secret_hash, secret_prefix, enabled, create_time, update_time) values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)

-- name: open.webhook.updateHead
update m05_webhook_subscription set 

-- name: open.webhook.setName
name = ?

-- name: open.webhook.setUrl
url = ?

-- name: open.webhook.setEventTypes
event_types = ?, event_key = ?

-- name: open.webhook.setEnabled
enabled = ?

-- name: open.webhook.setUpdateTime
update_time = ?

-- name: open.webhook.updateTail
 where id = ?

-- name: open.webhook.delete
delete from m05_webhook_subscription where id = ?

-- ===== Webhook 投递流水 =====

-- name: open.webhookDelivery.list
-- attempt 是「第几次尝试」（1 起，首次投递为 1），而库列 retry_count 是「重试次数」（0 起）：
-- 两者差一，页面列名是「尝试」，故对外给 +1 后的值，别让首次投递显示成「尝试 0 次」。
select id, subscription_id as "subscriptionId", event_type as "eventType", status, retry_count + 1 as "attempt", request_summary as "requestSummary", response_summary as "errorMessage", http_status as "httpStatus", duration_ms as "latencyMs", create_time as "createdAt", update_time as "updatedAt" from m05_webhook_delivery where subscription_id = ? order by id desc

-- name: open.webhookDelivery.count
select count(1) as c from m05_webhook_delivery where subscription_id = ?

-- name: open.webhookDelivery.insert
insert into m05_webhook_delivery (id, subscription_id, event_type, status, retry_count, request_summary, response_summary, http_status, duration_ms, create_time, update_time) values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)

-- name: open.webhookDelivery.deleteBySubscription
-- 零外键 ⇒ 删订阅一并清它的投递流水，免得留孤儿行
delete from m05_webhook_delivery where subscription_id = ?

-- ===== 外部连接器 =====

-- name: open.connector.list
select id, type, name, endpoint_url as "endpoint", config, enabled, create_time as "createTime", update_time as "updateTime" from m05_connector order by id desc

-- name: open.connector.count
select count(1) as c from m05_connector

-- name: open.connector.selectById
select id, type, name, endpoint_url as "endpoint", config, enabled, create_time as "createTime", update_time as "updateTime" from m05_connector where id = ?

-- name: open.connector.countType
-- 同类查重：唯一键就是「类型」一列（契约 uk_类型）——同类型第二条即冲突
select count(1) as c from m05_connector where type = ?

-- name: open.connector.insert
insert into m05_connector (id, type, name, endpoint_url, config, enabled, create_time, update_time) values (?, ?, ?, ?, ?, ?, ?, ?)

-- name: open.connector.updateHead
update m05_connector set 

-- name: open.connector.setType
type = ?

-- name: open.connector.setName
name = ?

-- name: open.connector.setEndpointUrl
endpoint_url = ?

-- name: open.connector.setConfig
config = ?

-- name: open.connector.setEnabled
enabled = ?

-- name: open.connector.setUpdateTime
update_time = ?

-- name: open.connector.updateTail
 where id = ?

-- name: open.connector.delete
delete from m05_connector where id = ?

-- ===== 事件目录（只读投影）=====

-- name: open.eventCatalog.configValue
-- 事件目录的 sys_config 覆盖项（与 notification.events 同一套口径：外置优先、常量兜底）
select config_value as "value" from sys_config where config_key = ?

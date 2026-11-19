-- 通知插件 SQL 目录：处理器按 key 引用（ctx.sql("notification.*")），源码不含 SQL 字面量。
-- 片段类语句（以空格开头 / 结尾）与基础语句拼接使用，前导 / 尾随空格是语义的一部分，原样保留。

-- name: notification.channelList.list
select id, name, type, enabled, config, scope, project_id as "projectId", work_type as "workType", create_time as "createTime", update_time as "updateTime" from notification_channel order by id desc

-- name: notification.channelDetail.select
select id, name, type, enabled, config, scope, project_id as "projectId", work_type as "workType", create_time as "createTime", update_time as "updateTime" from notification_channel where id = ?

-- name: notification.channelCreate.insert
insert into notification_channel (name, type, enabled, config, scope, project_id, work_type, create_time, update_time) values (?, ?, ?, ?, ?, ?, ?, ?, ?)
-- name: notification.channelCreate.countName
-- 渠道名全局唯一查重（S-173）：excludeId 让编辑时排除自己（新建传 0）。name 非空、无软删，键就是 name。
select count(1) as c from notification_channel where name = ? and id <> ?

-- name: notification.channelUpdate.exists
select id from notification_channel where id = ?

-- name: notification.channelUpdate.updateHead
update notification_channel set 

-- name: notification.channelUpdate.setName
name = ?

-- name: notification.channelUpdate.setType
type = ?

-- name: notification.channelUpdate.setEnabled
enabled = ?

-- name: notification.channelUpdate.setConfig
config = ?

-- name: notification.channelUpdate.setScope
scope = ?

-- name: notification.channelUpdate.setProjectId
project_id = ?

-- name: notification.channelUpdate.setWorkType
work_type = ?

-- name: notification.channelUpdate.setUpdateTime
update_time = ?

-- name: notification.channelUpdate.updateTail
 where id = ?

-- name: notification.channelDelete.delete
delete from notification_channel where id = ?

-- name: notification.channelRecords.where
where 1 = 1

-- name: notification.channelRecords.whereChannelId
 and channel_id = ?

-- name: notification.channelRecords.list
select id, channel_id as "channelId", status, message, create_time as "createTime" from notification_record 

-- name: notification.channelRecords.order
 order by id desc

-- name: notification.channelRecords.count
select count(*) from notification_record 

-- name: notification.notifier.configValue
select config_value as `value` from sys_config where config_key = ?

-- name: notification.channelTest.select
select id, name, type, config from notification_channel where id = ?

-- name: notification.notify.channels
select id, name, type, config, scope, project_id as "projectId", work_type as "workType" from notification_channel where enabled = 1 order by id

-- name: notification.record.insert
insert into notification_record (channel_id, status, message, create_time) values (?, ?, ?, ?)

-- name: notification.rule.deleteByChannel
-- 保存规则＝**整表替换**：先清该渠道全部规则行，再按提交的类别逐条插入（同 MonitorSave / ScenarioSave 口径）。
delete from notification_rule where channel_id = ?

-- name: notification.rule.insert
insert into notification_rule (channel_id, event_code) values (?, ?)

-- name: notification.rule.listByChannel
select event_code as "eventCode" from notification_rule where channel_id = ? order by event_code

-- name: notification.rule.all
-- 投递侧一次取全量规则，在内存里按渠道建索引（避免每个渠道一次查询）。
select channel_id as "channelId", event_code as "eventCode" from notification_rule

-- ===== 项目内会话（S-88 P1：msg 域）=====

-- 默认频道（topic 可空）：每「项目 × 类型」一个；不存在由发送侧隐式建。
-- name: notification.msgChannel.byScope
select id, topic, created_by as "createdBy", create_time as "createTime" from msg_channel where project_id = ? and work_type = ? and is_deleted = 0 order by id limit 1

-- name: notification.msgChannel.insert
insert into msg_channel (project_id, work_type, topic, created_by, create_time) values (?, ?, ?, ?, ?)

-- 会话消息流（升序，P1 取最近 200 条）。
-- name: notification.msgEntry.listByChannel
select e.id, e.body, e.mentions_json as "mentionsJson", e.create_time as "createTime", u.username as "authorUsername", u.nickname as "authorNickname" from msg_entry e left join sys_user u on u.id = e.author_id where e.channel_id = ? order by e.id desc limit 200

-- name: notification.msgEntry.insert
insert into msg_entry (channel_id, author_id, body, mentions_json, create_time) values (?, ?, ?, ?, ?)

-- 会话收件人解析（S-88 P1：@全部 / @角色:X / @成员:X）

-- name: notification.msg.members.all
select m.user_id as "userId", m.project_role as "projectRole" from sys_project_member m where m.project_id = ?

-- name: notification.msg.members.byRole
select m.user_id as "userId" from sys_project_member m where m.project_id = ? and m.project_role = ?

-- name: notification.msg.sender.role
select m.project_role as "projectRole" from sys_project_member m where m.project_id = ? and m.user_id = ?

-- name: notification.msg.user.byNameOrNickname
select id, username, nickname from sys_user where username = ? or nickname = ?

-- name: notification.msgEntry.byId
select e.id, e.channel_id as "channelId", e.body, e.mentions_json as "mentionsJson", e.create_time as "createTime", u.username as "authorUsername", u.nickname as "authorNickname" from msg_entry e left join sys_user u on u.id = e.author_id where e.id = ?

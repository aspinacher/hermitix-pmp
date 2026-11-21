-- 知识库插件 SQL 目录：处理器按 key 引用（ctx.sql("knowledge.*")），源码不含 SQL 字面量。
-- 片段类语句（以空格开头 / 结尾）与基础语句拼接使用，前导 / 尾随空格是语义的一部分，原样保留。

-- name: knowledge.list.insert
insert into knowledge_entry (project_id, work_type, kind, title, content, tags, author, pinned, views, likes, create_time, update_time, is_deleted) values (?, ?, ?, ?, ?, ?, ?, 0, 0, 0, ?, ?, 0)

-- name: knowledge.list.where
where project_id = ? and work_type = ? and is_deleted = 0

-- name: knowledge.list.whereKind
 and kind = ?

-- name: knowledge.list.whereTag
 and tags like ?

-- name: knowledge.list.whereKeyword
 and (title like ? or content like ? or tags like ?)

-- name: knowledge.list.orderHot
 order by pinned desc, likes desc, views desc, id desc

-- name: knowledge.list.orderRecent
 order by pinned desc, update_time desc, id desc

-- name: knowledge.list.list
select id, kind, title, content, tags, author, pinned, views, likes, create_time as "createTime", update_time as "updateTime" from knowledge_entry 

-- name: knowledge.knowledgeItem.select
select id, kind, title, content, tags, author, pinned, views, likes, create_time as "createTime", update_time as "updateTime" from knowledge_entry where id = ? and project_id = ? and work_type = ? and is_deleted = 0

-- name: knowledge.knowledgeItem.delete
update knowledge_entry set is_deleted = 1, update_time = ? where id = ?

-- name: knowledge.knowledgeItem.update
update knowledge_entry set kind = ?, title = ?, content = ?, tags = ?, pinned = ?, update_time = ? where id = ?

-- name: knowledge.knowledgeItem.viewInc
update knowledge_entry set views = views + 1 where id = ?

-- name: knowledge.like.exists
select entry_id from knowledge_like where entry_id = ? and username = ?

-- name: knowledge.knowledgeLike.exists
select id from knowledge_entry where id = ? and project_id = ? and work_type = ? and is_deleted = 0

-- name: knowledge.knowledgeLike.delete
delete from knowledge_like where entry_id = ? and username = ?

-- name: knowledge.knowledgeLike.dec
update knowledge_entry set likes = case when likes > 0 then likes - 1 else 0 end where id = ?

-- name: knowledge.knowledgeLike.insert
insert into knowledge_like (entry_id, username, create_time) values (?, ?, ?)

-- name: knowledge.knowledgeLike.inc
update knowledge_entry set likes = likes + 1 where id = ?

-- name: knowledge.knowledgeLike.likes
select likes from knowledge_entry where id = ?

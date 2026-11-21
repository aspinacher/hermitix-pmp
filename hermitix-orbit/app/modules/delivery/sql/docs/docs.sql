-- docs 插件 SQL 目录：代码按 key 引用（ctx.sql("docs.*")），源码里不含任何 SQL 字面量。
-- 片段类语句（以空格开头，如 .andId / .personalExclusion / .list.order / .tree.order）与基础语句拼接使用，**前导空格是语义的一部分**。

-- name: docs.nodeJoin
 left join doc_node n on n.document_id = d.id left join doc_meta m on m.document_id = d.id

-- name: docs.from.personal
from doc_document d join doc_personal p on p.document_id = d.id
-- name: docs.from.scope
from doc_document d join doc_scope s on s.document_id = d.id
-- name: docs.where.personal
where d.is_deleted = 0 and p.user_id = ?
-- name: docs.where.project
where d.is_deleted = 0 and d.project_id = ?
-- name: docs.where.type
where d.is_deleted = 0 and d.project_id = ? and s.work_type = ?
-- name: docs.personalExclusion
 and not exists (select 1 from doc_personal p where p.document_id = d.id)
-- name: docs.andId
 and d.id = ?

-- name: docs.select.idScope
select d.id

-- name: docs.node.parentOfDoc
select parent_doc_id as "parentId" from doc_node where document_id = ?
-- name: docs.node.maxOrderTop
select coalesce(max(order_index), -1) + 1 as next from doc_node where parent_doc_id is null
-- name: docs.node.maxOrder
select coalesce(max(order_index), -1) + 1 as next from doc_node where parent_doc_id = ?
-- name: docs.node.updateParent
update doc_node set parent_doc_id = ? where parent_doc_id = ?
-- name: docs.node.deleteByDoc
delete from doc_node where document_id = ?
-- name: docs.node.insert
insert into doc_node (document_id, parent_doc_id, order_index) values (?, ?, ?)

-- name: docs.document.insert
insert into doc_document (project_id, title, content, creator, create_time, update_time, is_deleted) values (?, ?, ?, ?, ?, ?, 0)
-- name: docs.document.softDelete
update doc_document set is_deleted = 1, update_time = ? where id = ? and is_deleted = 0
-- name: docs.document.update
update doc_document set title = ?, content = ?, update_time = ? where id = ? and is_deleted = 0
-- name: docs.personal.insert
insert into doc_personal (document_id, user_id) values (?, ?)
-- name: docs.scope.insert
insert into doc_scope (document_id, work_type) values (?, ?)
-- name: docs.meta.insert
insert into doc_meta (document_id, kind, folder_id) values (?, ?, null)
-- name: docs.meta.updateKind
update doc_meta set kind = ? where document_id = ?

-- name: docs.share.deleteByDoc
delete from doc_share where document_id = ?
-- name: docs.share.insert
insert into doc_share (token, document_id, create_time) values (?, ?, ?)
-- name: docs.share.selectToken
select token from doc_share where document_id = ?
-- name: docs.scope.existsDoc
select d.id from doc_document d join doc_scope s on s.document_id = d.id where d.id = ? and d.project_id = ? and s.work_type = ? and d.is_deleted = 0

-- name: docs.detail.select
select d.id, d.title, d.content, d.creator, d.create_time as "createTime", d.update_time as "updateTime", coalesce(m.kind, 'MARKDOWN') as kind, n.parent_doc_id as "parentId"

-- name: docs.list.list
select d.id, d.title, d.creator, d.create_time as "createTime", d.update_time as "updateTime", coalesce(m.kind, 'MARKDOWN') as kind, n.parent_doc_id as "parentId"
-- name: docs.list.count
select count(*)
-- name: docs.list.order
 order by d.update_time desc, d.id desc
-- name: docs.list.whereKeyword
 and (d.title like ? or d.content like ?)
-- name: docs.list.whereKind
 and coalesce(m.kind, 'MARKDOWN') = ?

-- name: docs.tree.select
select d.id, d.title, d.creator, d.update_time as "updateTime", coalesce(m.kind, 'MARKDOWN') as kind, n.parent_doc_id as "parentId", coalesce(n.order_index, 0) as "orderIndex",
-- name: docs.tree.workTypeNull
null as "workType"
-- name: docs.tree.workTypeScoped
s.work_type as "workType"
-- name: docs.tree.order
 order by coalesce(n.order_index, 0), d.id

-- name: docs.public.select
select d.title, d.content, d.creator, d.update_time as "updateTime", coalesce(m.kind, 'MARKDOWN') as kind from doc_share sh join doc_document d on d.id = sh.document_id left join doc_meta m on m.document_id = d.id where sh.token = ? and d.is_deleted = 0

-- name: note.exists
select id from note where id = ? and user_id = ?

-- name: note.insert
insert into note (user_id, content, color, create_time, update_time) values (?, ?, ?, ?, ?)

-- name: note.update
update note set content = ?, color = ?, update_time = ? where id = ? and user_id = ?

-- name: note.delete
delete from note where id = ? and user_id = ?

-- name: note.idsByUser
select id from note where user_id = ?

-- name: note.deleted.insert
-- 此句是 SQLite 口径；MySQL 由同目录 note-mysql.sql 用 `insert ignore` 覆盖（见那里的说明）。
insert or ignore into note_deleted (note_id, deleted_at) values (?, ?)

-- name: note.deleted.delete
delete from note_deleted where note_id = ?

-- name: note.restore.delete
delete from note_deleted where note_id = ? and note_id in (select id from note where user_id = ?)

-- name: note.pos.insert
insert into note_pos (note_id, x, y, w, h) values (?, ?, ?, ?, ?)

-- name: note.pos.update
update note_pos set x = ?, y = ?, w = ?, h = ? where note_id = ?

-- name: note.pos.delete
delete from note_pos where note_id = ?

-- name: note.tag.insert
insert into note_tag (note_id, tag, update_time) values (?, ?, ?)

-- name: note.tag.update
update note_tag set tag = ?, update_time = ? where note_id = ?

-- name: note.tag.delete
delete from note_tag where note_id = ?

-- name: note.noteCanvas.insert
insert into note_note_canvas (note_id, canvas_id) values (?, ?)

-- name: note.noteCanvas.delete
delete from note_note_canvas where note_id = ?

-- name: note.canvas.list
select c.id, c.name, c.order_index as "orderIndex", c.create_time as "createTime", c.update_time as "updateTime", (select count(*) from note n   left join note_deleted d on d.note_id = n.id   join note_note_canvas x on x.note_id = n.id   where x.canvas_id = c.id and d.note_id is null) as "noteCount" from note_canvas c where c.user_id = ? and c.is_deleted = 0 order by c.order_index, c.id

-- name: note.canvas.exists
select id from note_canvas where user_id = ? and name = ? and is_deleted = 0

-- name: note.canvas.renameExists
select id from note_canvas where user_id = ? and name = ? and is_deleted = 0 and id <> ?

-- name: note.canvas.existsById
select id from note_canvas where id = ? and user_id = ? and is_deleted = 0

-- name: note.canvas.selectName
select name from note_canvas where id = ? and user_id = ? and is_deleted = 0

-- name: note.canvas.rename
update note_canvas set name = ?, update_time = ? where id = ? and user_id = ?

-- name: note.canvas.softDelete
-- 软删时把 name 改名（S-40/S-164）：唯一键不含 is_deleted，不改名则同名便签墙删过一次就再也建不回来。
-- 原名由上层保留（便签墙删除后其内容仍在，名字随删除动作一并让位）。
update note_canvas set is_deleted = 1, name = concat(name, '#deleted-', id), update_time = ? where id = ? and user_id = ? and is_deleted = 0

-- name: note.canvas.noteIds
select x.note_id as "noteId" from note_note_canvas x where x.canvas_id = ?

-- name: note.canvas.next
select coalesce(max(order_index), -1) + 1 as next from note_canvas where user_id = ?

-- name: note.canvas.insert
insert into note_canvas (user_id, name, order_index, create_time, update_time, is_deleted) values (?, ?, ?, ?, ?, 0)

-- name: note.clear.canvasIds
select n.id as id from note n join note_note_canvas x on x.note_id = n.id where n.user_id = ? and x.canvas_id = ?

-- name: note.list.base
select n.id, n.content, n.color, n.create_time as "createTime", n.update_time as "updateTime", coalesce(g.tag, '') as tag, coalesce(p.x, 0) as x, coalesce(p.y, 0) as y, coalesce(p.w, 220) as w, coalesce(p.h, 140) as h, x.canvas_id as "canvasId" from note n left join note_pos p on p.note_id = n.id left join note_tag g on g.note_id = n.id left join note_note_canvas x on x.note_id = n.id left join note_deleted d on d.note_id = n.id where n.user_id = ? and d.note_id is null 

-- name: note.list.whereDefault
and x.note_id is null

-- name: note.list.whereCanvas
and x.canvas_id = ?

-- name: note.list.order
 order by n.update_time desc, n.id desc

-- note 插件的 **MySQL 方言**语句（`sql/note-mysql.sql`）。
--
-- 背景：`insert or ignore` 只有 SQLite 认，MySQL 要么 `insert ignore`、要么
-- `on duplicate key update`。这类幂等插入到处都有，所以 PluginRuntime 的 SQL 目录
-- 加载加了方言分层：共通文件（note.sql）先载、本文件后载——**同 key 覆盖**。
-- 于是这里只写两方言真有差异的那几条，其余语句仍走共通文件。

-- name: note.deleted.insert
-- note_deleted 主键是 note_id：重复删（幂等）时 ignore 掉第二次插入。
insert ignore into note_deleted (note_id, deleted_at) values (?, ?)

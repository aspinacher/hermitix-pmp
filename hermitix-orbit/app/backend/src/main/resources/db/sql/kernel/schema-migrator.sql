-- 插件 schema 迁移器的 history 表存在性探测（information_schema 内省；双方言同构）。
-- 外置原因：合规规范「源码不含 SQL 字面量」（41 册 §3.2 配套）。
select count(1) as c from information_schema.tables where table_schema = database() and table_name = ?

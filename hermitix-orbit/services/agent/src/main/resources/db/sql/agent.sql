-- 压测执行机（agent）的**命名 SQL 目录**：与内核 / 各插件同一套约定（`-- name: <key>` 起一条语句，
-- 直到下一条或文件尾；`--` 注释行忽略）。执行机是**独立部署模块**（不依赖内核），故自带一份最小目录——
-- 迁移 SQL 时只看这里，源码里不再出现 SQL 字面量。
--
-- 动态标识符（表名 / 列名）由 String.format 填 `%s`；值一律走 `?` 占位符，天然防注入。

-- name: agent.jdbc.sampleInsert
insert into %s (%s) values (%s)

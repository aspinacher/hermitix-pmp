---
name: hermitix-orbit-data-stack
description: hermitix-orbit 数据/存储：默认 SQLite / 生产 MySQL；重构期表结构·字段名可直接改（发布后恢复「只建不改」）；FileStore local·rustfs；CacheStore 进程内·Redis；容器全栈交付
metadata: 
  node_type: memory
  type: project
  originSessionId: dc7f1ca0-fd18-4bff-b3b9-e6b91cd38aed
  modified: 2026-10-24T16:30:19.807Z
---

hermitix-orbit 的数据 / 存储 / 部署形态（非 Spring、自研内核时代）。

- **数据源**：默认**内嵌 SQLite**（`jdbc:sqlite:…`，连接池固定 1，杜绝 SQLITE_BUSY）；生产 **MySQL**
  （`DB_URL` 非 `jdbc:sqlite` 即判为 MySQL）。
- **建表口径（分两期）**：脚本只用 `create table if not exists`。**重构期（首个正式版发布之前）表结构与
  字段名「该改就改」**——改列名 / 改结构 / 删列**直接改 DDL**，库**重建**（`docker compose down -v`）即可，
  **不写迁移、不留旧列/旧表、不留兼容列**；**发布后恢复「只建不改」**（结构变更走显式迁移脚本，可重跑幂等先备份）。
  用户 2026-10-25 裁决：尚无正式版＝没有存量数据要背，为兼容保留旧名只会把错名字固化进契约。
  SQLite / MySQL 各一份脚本（内核 + 各插件）。**实例**：`work_type` → `work_type` 全链路改名（372 文件：
  列名 / Java 标识 / 清单 `workTypes` / 前端 / fixtures / e2e；库重建；`mvn test` 全绿）。
- **缓存 `CacheStore`**：`MemoryCacheStore`（默认，进程内 TTL）或 `RedisCacheStore`（配 `REDIS_URL`，多实例共享）。
  **双重降级**（连不上→进程内、单次失败→按未命中）。首个消费者是权限表缓存（写后即失效，TTL 兜底）。
  原则：缓存是优化不是依赖；JWT 无状态 + `sys_user.token_epoch` 吊销（无黑名单）。
- **文件存储 `FileStore`**：`FILE_STORE=local`（`./data/uploads`）或 `s3`（手写 SigV4，只 PUT/GET/DELETE）。
  compose 默认 `s3`，走栈内 **rustfs**。
- **容器 = 全栈**：`docker compose up` 起 **app + MySQL + Redis + rustfs**（+ 可观测）；`--task deploy` 一条命令重建并等 `/health`。

关联：[[hermitix-orbit-plugin-system]]、[[hermitix-orbit-build-env]]。

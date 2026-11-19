# 插件 SQL 的注释行必须带 -- 前缀

**Why**：S-109-P1 首片的 schema 横幅用了裸等号行（`============`，前后行都有 `-- `
但收尾行漏了）——MySQL 不认裸等号为注释，schema 初始化直接炸（app 容器起不来，
fresh 部署「等就绪超时 600s」失败）。SQLite 容忍、MySQL 不容忍，双方言 DDL 必须按
更严的方言写。

**How to apply**：插件 db/*.sql 里任何分隔横幅/装饰行一律 `-- ====...`；
新增 DDL 后跑一次 `deploy --fresh` 验证 schema 初始化（smoke 绿才算数）。
顺带：--fresh 指纹命中缓存会跳过重建（假 fresh），核对指纹是否更新。

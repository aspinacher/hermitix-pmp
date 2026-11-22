-- S-309 R5-3 / FP-11：旧表退役收官——四表读写已全部切 ops_resource（R2/R3-2/R5-3），
-- 生产 SQL 目录（ops.sql）对本四表零引用（精确扫描实证），数据已由 V2 一次性迁入。
-- ops_interpreter **保留**：解释器注册表是活配置数据（S-227/S-277 脚本语言解析链在用），不属于旧模型。
drop table if exists ops_node;
drop table if exists ops_action;
drop table if exists ops_pipeline;
drop table if exists ops_run;

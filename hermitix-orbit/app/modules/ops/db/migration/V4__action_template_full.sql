-- S-309 R3-2：ActionTemplate **全字段重同步**（修复 R1 迁移的有损映射）。
-- R1 的 V2 只把 command/params/interpreter/description/kind 迁进 spec、category/builtin 迁进 labels，
-- 漏了 code / stop_command / artifact_id / effect / default_port / config 六列——
-- 动作存储切到 ops_resource 后（R3-2），这六列是执行语义的一部分，缺了即行为退化。
-- ops_action 在 R5 前仍是迁移源（真源），按名关联全量重写 spec/labels；幂等可重跑。
-- json_object 对 NULL 参数双方言实证均落 JSON null（H2 2.3.232 探针 + MySQL 既有行为）。
-- ⚠ 写法用**关联子查询**而非 MySQL 的 update-join：H2 不认后者（expected "SET"），
--   子查询对双方言等价（H2/MySQL 的 UPDATE 关联子查询都支持引用外表行）。
update ops_resource
   set labels = (select json_object('category', a.category, 'builtin', a.builtin)
                   from ops_action a where a.name = ops_resource.name),
       spec = (select json_object('code', a.code, 'kind', a.kind, 'description', a.description,
                                  'example', a.example, 'command', a.command, 'stopCommand', a.stop_command,
                                  'interpreter', a.interpreter, 'artifactId', a.artifact_id,
                                  'effect', a.effect, 'params', a.params, 'defaultPort', a.default_port,
                                  'config', a.config)
                 from ops_action a where a.name = ops_resource.name),
       status = json_object('phase', 'Active'),
       modify_time = now(6)
 where kind = 'ActionTemplate'
   and exists (select 1 from ops_action a where a.name = ops_resource.name);

-- S-309 R1：运维中心资源模型——统一资源表 + kind 注册 + 旧数据一次性迁移（推翻式重构第一步）。
-- 旧表在本节点保留只读（数据已迁入），R5 节点删除。
-- 列名以 V1/show columns 实证为准（ops_node 无 access/creator；ops_action 无 creator；
-- ops_pipeline 无 scope/creator；ops_run 用 trigger_by；ops_pool 无 domain 单列）。
-- S-309 R2 修正：labels/annotations/spec/status/spec_schema 一律 **text**（原 json）——
-- H2 实证：json 列对字符串参数（含 cast as json）一律「包成 JSON 字符串标量」而非解析，
-- 参数化写入在 H2 上无法正确落对象；text 列双方言行为一致（json_object / 字符串参数都正常），
-- 结构语义由 handler 侧 Jackson 序列化保证。存量库走小手术重建本表，无 checksum 冲突。

create table if not exists ops_resource (
    id          bigint       not null auto_increment,
    kind        varchar(64)  not null,
    name        varchar(255) not null,
    namespace   varchar(64)  not null default 'default',
    labels      text         null,
    annotations text         null,
    spec        text         null,
    status      text         null,
    generation  bigint       not null default 1,
    uid         varchar(64)  not null,
    creator     varchar(64),
    create_time datetime(6),
    modify_time datetime(6),
    primary key (id),
    unique key uk_ops_resource (kind, namespace, name),
    key idx_ops_resource_kind (kind)
) engine = innodb default charset = utf8mb4;

create table if not exists ops_resource_kind (
    kind        varchar(64)  not null primary key,
    plural      varchar(64)  not null,
    description varchar(255),
    spec_schema text         null,
    create_time datetime(6)
) engine = innodb default charset = utf8mb4;

-- insert ignore：插件 reload/重装会重放迁移，kind 注册必须幂等（迁移器铁律：create-if-not-exists + insert ignore）
insert ignore into ops_resource_kind (kind, plural, description, create_time) values
    ('Machine',        'machines',         '可寻址执行目标（统一 ops_node 与 executor_node）', now(6)),
    ('MachineClass',   'machineclasses',   '设备类型＝执行路径声明', now(6)),
    ('Pool',           'pools',            '资源池（成员=spec.selector 圈定）', now(6)),
    ('ActionTemplate', 'actiontemplates',  '动作模板（内置种子+自建）', now(6)),
    ('Pipeline',       'pipelines',        '编排', now(6)),
    ('Run',            'runs',             '一次编排运行', now(6)),
    ('EngineVersion',  'engineversions',   '引擎版本（字节留制品库，storeKey 引用）', now(6)),
    ('EngineInstall',  'engineinstalls',   '声明式装机（控制器生成部署编排）', now(6)),
    ('Event',          'events',           '统一事件流', now(6));

-- Machine ← ops_node（tags 进 labels 单键；status/last_seen 进 status）
insert into ops_resource (kind, name, namespace, labels, annotations, spec, status, generation, uid, creator, create_time, modify_time)
select 'Machine', n.name, 'default',
       json_object('domain', 'ops', 'tags', n.tags),
       null,
       json_object('address', n.address, 'deviceType', n.device_type, 'description', n.description),
       json_object('phase', n.status, 'lastSeen', n.last_seen),
       1, replace(uuid(), '-', ''), 'migration', now(6), now(6)
from ops_node n
where not exists (select 1 from ops_resource r where r.kind = 'Machine' and r.name = n.name);

-- Machine ← executor_node（perf 执行机，label domain=perf；并发/心跳进 status）
insert into ops_resource (kind, name, namespace, labels, annotations, spec, status, generation, uid, creator, create_time, modify_time)
select 'Machine', e.name, 'default',
       json_object('domain', 'perf'),
       null,
       json_object('address', e.address, 'concurrency', e.concurrency),
       json_object('phase', e.status, 'runningTasks', e.running_tasks, 'lastHeartbeat', e.last_heartbeat),
       1, replace(uuid(), '-', ''), 'migration', now(6), now(6)
from executor_node e
where not exists (select 1 from ops_resource r where r.kind = 'Machine' and r.name = e.name);

-- ActionTemplate ← ops_action（command/params/interpreter 进 spec；builtin 进 labels）
insert into ops_resource (kind, name, namespace, labels, annotations, spec, status, generation, uid, creator, create_time, modify_time)
select 'ActionTemplate', a.name, 'default',
       json_object('category', a.category, 'builtin', a.builtin),
       null,
       json_object('command', a.command, 'params', a.params, 'interpreter', a.interpreter,
                   'description', a.description, 'kind', a.kind),
       json_object('phase', 'Active'),
       1, replace(uuid(), '-', ''), 'migration', now(6), now(6)
from ops_action a
where not exists (select 1 from ops_resource r where r.kind = 'ActionTemplate' and r.name = a.name);

-- Pipeline ← ops_pipeline（steps/inputs 进 spec；is_deleted=0）
insert into ops_resource (kind, name, namespace, labels, annotations, spec, status, generation, uid, creator, create_time, modify_time)
select 'Pipeline', p.name, 'default',
       null,
       null,
       json_object('description', p.description, 'steps', p.steps, 'inputs', p.inputs),
       json_object('phase', 'Active'),
       1, replace(uuid(), '-', ''), 'migration', now(6), now(6)
from ops_pipeline p
where p.is_deleted = 0
  and not exists (select 1 from ops_resource r where r.kind = 'Pipeline' and r.name = p.name);

-- Run ← ops_run（结果/统计进 status；trigger_by 记 creator）
insert into ops_resource (kind, name, namespace, labels, annotations, spec, status, generation, uid, creator, create_time, modify_time)
select 'Run', concat('run-', r.id), 'default',
       json_object('pipeline', r.pipeline_name),
       null,
       json_object('pipeline', r.pipeline_name, 'pipelineId', r.pipeline_id),
       json_object('phase', r.status, 'results', r.results, 'passed', r.passed, 'failed', r.failed),
       1, replace(uuid(), '-', ''), r.trigger_by, now(6), now(6)
from ops_run r
where not exists (select 1 from ops_resource r2 where r2.kind = 'Run' and r2.name = concat('run-', r.id));

-- Pool ← ops_pool（scope/node_kind/domains 进 labels；is_deleted=0）
insert into ops_resource (kind, name, namespace, labels, annotations, spec, status, generation, uid, creator, create_time, modify_time)
select 'Pool', p.name, 'default',
       json_object('scope', p.scope, 'nodeKind', p.node_kind, 'domains', p.domains),
       null,
       json_object('description', p.description, 'projectId', p.project_id, 'workType', p.work_type),
       json_object('phase', 'Active'),
       1, replace(uuid(), '-', ''), 'migration', now(6), now(6)
from ops_pool p
where p.is_deleted = 0
  and not exists (select 1 from ops_resource r where r.kind = 'Pool' and r.name = p.name);

-- EngineVersion ← perf_engine_pack：**本块已移除（S-309 R2 / FP-06 修复）**。
-- 原块引用 spec-performance 插件的表——插件迁移按字母序执行时 ops 先于 spec-performance，
-- 全新库（H2 测试轨 / 全新 MySQL 同构）在此必炸（H2 集成套件 2 错实证）。
-- 引擎版本数据不做迁移期搬迁：kind 注册保留，数据随 R4 EngineInstall/运行时链路重建。

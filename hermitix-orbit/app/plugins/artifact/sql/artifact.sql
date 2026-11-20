-- 制品库插件 SQL 目录：处理器按 key 引用（ctx.sql("artifact.*")），源码里不含任何 SQL 字面量。
-- 片段类语句（以空格开头 / 结尾）与基础语句拼接使用，前导 / 尾随空格是语义的一部分，原样保留。
--
-- 本目录原属内核（`kernel.artifact.*`，S-166 2026-11-01 把制品下沉内核）。
-- 2026-11-06 用户令「制品库不应该下沉到内核 / 公共的能力应该实现公共组件 / 内核应该稳定不可变」，
-- 制品库改为公共组件插件，六条 key 随之从 `kernel.artifact.*` 改为 `artifact.*`。
--
-- **谁在读这些 key**：本插件的 `ArtifactHandler`、`ops.OpsArtifactHandler`、
-- `ops.ArtifactPublicDownload`、`spec-performance.PerfEngineHandler`。
-- 后三者在清单里 `requires: ["artifact"]`——跨插件读 SQL key 是**按 key 引用**，
-- 不是「插件间互读表」：目录是一处定义、只读不写对方的状态，归属仍是本插件。

-- name: artifact.list
-- 列表（**不带存储键与令牌**——那是内部信息，不必下发）
select id, category, name, version, filename, size_bytes as "sizeBytes", mime, sha256,
       description, uploader, create_time as "createTime"
from artifact
where is_deleted = 0
order by category, id desc
-- name: artifact.byId
select id, category, name, version, filename, store_key as "storeKey", size_bytes as "sizeBytes",
       mime, sha256, download_token as "downloadToken"
from artifact where id = ? and is_deleted = 0
-- name: artifact.detail
-- **单体读**（`GET /api/v1/artifacts/{id}`，S-226）：详情含**匿名下载令牌**，但**不带存储键**。
--
-- 为什么要有这条：挡板「部署」要按实例绑定的制品 id 取令牌下发给目标机
-- （`mock/frontend/src/mockOps.ts` 的 `deployInstance`）——原先它在 ops 的壳里
-- （`GET /ops/artifacts/{id}`），合并后制品只归制品库一处，故这条口**搬进制品库**。
--
-- **令牌要下发、存储键不下发**：令牌是「谁来拉这个包」的凭据（目标机上没有平台 JWT，
-- 令牌本身就是授权）；存储键是内部实现（换存储后端会变），不该出去。
select id, category, name, version, filename, size_bytes as "sizeBytes", mime, sha256,
       description, uploader, download_token as "downloadToken", create_time as "createTime"
from artifact where id = ? and is_deleted = 0
-- name: artifact.byToken
-- 匿名下载口用：凭令牌拿存储键（令牌本身就是授权，目标机上没有平台 JWT）
select id, category, name, filename, store_key as "storeKey", mime from artifact
where download_token = ? and is_deleted = 0
-- name: artifact.insert
insert into artifact (category, name, version, filename, store_key, size_bytes, mime, sha256,
                      description, uploader, download_token, create_time, is_deleted)
values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 0)
-- name: artifact.existsLike
-- 同名同版本只留一条：重复上传即冲突，不悄悄堆两份
select id from artifact where category = ? and name = ?
  and (version = ? or (? is null and version is null)) and is_deleted = 0
-- name: artifact.delete
-- 软删：保留行（历史可追）但令牌随之失效（list / byId / byToken 都带 is_deleted = 0）
update artifact set is_deleted = 1 where id = ?

-- ===== 引用计数：谁在用这个制品（S-234 P0）=====
--
-- **为什么放在制品库这一侧**：制品是**被引对象**，「有没有人在用我」这个判据该由它自己说
-- （同 S-233 的「判据是制品库的事，该由制品库自己说」）。
--
-- **为什么读别的插件的表**：引用方散在三个插件里（引擎包在 spec-performance、挡板实例在 mock、
-- 动作在 ops）。若让三个插件各报各的，制品库要拼三份协议；由制品库统一去数，
-- 引用方只需在自己的写入口保证「存进来的是真 id」。
--
-- ⚠️ **读对方表 ≠ 插件互写**：只读不写对方的状态（见本目录头注释的约定），
-- 且**对方的表可能不存在**（那个插件没启用）——故处理器对每条查询**独立容错**，
-- 取不到就当「没人引用」（不是报错）：**判据缺席 ≠ 有引用**。
--
-- **口径**：只数**未软删**的引用方行——软删的引用方已经不用这个包了。

-- 压测引擎安装包引用了它（spec-performance 插件；S-306 起包登记在 engine_pack，
-- 旧表 perf_engine_pack 为迁移期快照——回填保 id，读新表即覆盖存量+增量）
-- name: artifact.usage.byEnginePack
select count(1) as c from engine_pack where artifact_id = ?

-- 挡板实例绑定了它作为运行时（mock 插件）
-- name: artifact.usage.byMockInstance
select count(1) as c from mock_instance
where deploy_artifact_id = ? and is_deleted = 0

-- 运维动作引用了它（ops 插件；S-234 P1 才有这一列）
--
-- **这条是 P1 补的**：动作引用制品前，「制品 → 动作」这条链**完全断了**
-- （模板里只有 {token}，动作不知道自己对应哪个制品）⇒ 制品删了没人拦。
-- 动作引了制品 ⇒ 制品不能删（删了那条动作下次执行就拉不到包）。
-- name: artifact.usage.actionTemplates
-- S-309 R3-2：动作 = ActionTemplate 资源——artifactId 活在 spec JSON 里，H2 无 JSON 函数
-- 不能 SQL 过滤 ⇒ 计数/明细都取**资源行原文**，由 ArtifactUsage 在 Java 侧比对（容错口径不变）。
select id, name, spec from ops_resource where kind = 'ActionTemplate'

-- ---------- 「谁在用」的**明细**（S-234 P6）----------
--
-- **为什么计数不够**：删除被拦时只说「有 3 个挡板实例在用」，
-- 用户还得自己去挡板列表里一个个找 ⇒ 「知道被拦了，但不知道该改哪个」。
-- ⇒ 引用方的**主键 + 名字**要能取回来，界面直接列出来。
--
-- 口径与上面三条一致：只列**未软删**的引用方行。
-- ⚠️ 各引用方的表**可能不在**（那个插件没启用）⇒ 处理器对每条**独立容错**。

-- name: artifact.usage.enginePacks
-- 同上：**只取必然存在的列**（id / version）。`engine_code` 必有，但**新加的列**在老库上可能没有
-- （S-234 P1 改过 ops_action 的 DDL，老库未重建 ⇒ `ops_action.code` 不存在）⇒
-- 查它报「列不存在」，明细**被容错吞成空** ⇒ 「静默的空清单」，比报错更坏。
select id, version as label from engine_pack where artifact_id = ?

-- name: artifact.usage.mockInstances
-- ⚠️ **只取必然存在的列**（id / name）——`system_code` 是**可空**的，老库或别的插件版本里
-- 可能压根没这一列 ⇒ 查它会报「列不存在」，而明细查询**被容错吞掉** ⇒
-- 用户看到「没人在用」却其实有 ⇒ **静默的空清单**，比报错更坏。
select id, name as label from mock_instance
where deploy_artifact_id = ? and is_deleted = 0

-- ===== 制品分类目录（S-224）=====
-- 真源：表 `artifact_category`（S-275：无任何内置预置，分类由用户自建；
-- 上传侧对空目录保持「不限」的兼容语义）。
-- name: artifact.category.list
select id, code, name, description, icon, extensions, downloadable, builtin,
       sort_order as "sortOrder", create_time as "createTime", update_time as "updateTime"
from artifact_category where is_deleted = 0 order by sort_order, code
-- name: artifact.category.get
select id, code, name, description, icon, extensions, downloadable, builtin,
       sort_order as "sortOrder", create_time as "createTime", update_time as "updateTime"
from artifact_category where id = ? and is_deleted = 0
-- 查重：同 code 已存在（未删）→ 1005。excludeId 给编辑时排除自己。
-- name: artifact.category.countCode
select id from artifact_category where code = ? and is_deleted = 0 and id <> ?
-- 删之前查：这个分类下还有几个制品——有就不许删（否则那些制品变成没归属的孤儿）。
-- name: artifact.category.countArtifacts
select count(1) as c from artifact where category = ? and is_deleted = 0
-- name: artifact.category.insert
insert into artifact_category (code, name, description, icon, extensions, downloadable,
                               builtin, sort_order, create_time, update_time, is_deleted)
values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 0)
-- name: artifact.category.update
update artifact_category set name = ?, description = ?, icon = ?, extensions = ?,
       downloadable = ?, sort_order = ?, update_time = ? where id = ? and is_deleted = 0
-- **软删**（同设备类型的口径）：行留着（历史可追），但不再出现在清单里。
-- name: artifact.category.delete
update artifact_category set is_deleted = 1, update_time = ? where id = ? and is_deleted = 0
-- 分类 code 清单（给上传时校验分类合法性用）：取表里的，没表就回落配置键。
-- name: artifact.category.codes
select code from artifact_category where is_deleted = 0 order by sort_order, code
-- 某分类的**扩展名白名单**（上传时按它校验；空 = 不限）。
-- name: artifact.category.extensions
select extensions from artifact_category where code = ? and is_deleted = 0

-- ===== 首页数据看板 =====

-- name: artifact.dashboard.total
select count(*) as `value` from artifact where is_deleted = 0

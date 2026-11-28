# defect（M11 缺陷域）

从 `delivery` 拆出的独立后端插件。Java 包名仍为 `com.bb_docs.hermitix.orbit.defect`，SQL key 仍为 `defect.*`，以保持事件订阅、通知和既有调用兼容；运行期表统一为七张 `m11_*` 表。

## 一、接口与页面

`module.json` 承接原 26 条 API，并新增：

- `POST /api/v1/projects/{projectSlug}/{workType}/cases/{id}/defects`
- `POST /api/v1/projects/{projectSlug}/{workType}/requirements/{id}/defects`

合计 **28 API**。原流转写路径保持单数 `/defects/{id}/transition`，可用流转读取路径保持 `/defects/{id}/transitions`。

转缺陷请求体沿用普通新建字段；`title` / `description` 缺省时分别读取 `test_case.name/description` 或 `lc_requirement.title/description`。来源只读校验，不跨域写源表；缺陷、`CASE` / `REQUIREMENT` 关联和可选 `attachments[]` 在同一事务落库。附件主契约为 `/api/v1/me/uploads` 返回的 token 字符串数组，后端只读 `sys_upload` 补齐元数据；同时兼容既有 `{token, filename, contentType, size}` 对象项。成功 `data` 为 `{id, status: "NEW"}`。发布事件仍为 `defect.changed`；进入 `VERIFIED` 时另发 `m11.defect.verified`。

前端路由 key 为 `defect.list`、`defect.detail`、`defect.categories`、`defect.stats`；统计页路径 `/defects/stats`，权限 `defect:view`。

## 二、权限：运行期 ↔ 目标态映射（暂定，挂甲类 #3）

保留六个旧码，并增加五个细粒度 BUTTON 码；新码 parent 均为 `defect:view`。目标态公式尚未裁定，本表仅维护映射，不宣称甲类 #3 已裁。

| 目标态权限点 | 运行期权限码 | 覆盖端点族 |
|---|---|---|
| `m11_defect_manage` | `defect:manage` / `defect:create` / `defect:edit` / `defect:delete` | 缺陷 CRUD、迭代归属、两条转缺陷 |
| `m11_defect_transition` | `defect:transition` | 状态流转写入 |
| `m11_defect_link` | `defect:link` | 关联新增与删除 |
| `m11_defect_attachment` | `defect:attachment` | 附件新增与删除 |
| `m11_defect_category_manage` | `defect:category:manage` | 类型字典写入 |
| `m11_defect_external_manage` | `defect:external:manage` | 外部同步配置与推送 |
| （兼容只读码） | `defect:view` / `defect:view:project` | 既有只读接口与项目聚合视图 |

`VIEWER` 仅授两个旧只读码；`CONTRIBUTOR` / `MAINTAINER` 承接旧写码并增加五个细粒度码。

## 三、七张运行期表

`m11_defect`、`m11_defect_transition`、`m11_defect_link`、`m11_defect_attachment`、`m11_defect_category`、`m11_defect_external_config`、`m11_defect_external`。字段与历史 V207 一致，主键暂保留 `bigint auto_increment`（乙类 #11 未裁）。

`delivery/db/migration/V207__defect_init.sql` 是**历史兼容文件，必须字节不变保留**：`PluginSchemaMigrator` 按 pluginId 维护独立 Flyway history，删除历史脚本会使存量 `delivery_schema_history` validate 失败。新代码只读写 `m11_*`，V207 不再是运行期表真源；本模块唯一建表真源为 `db/migration/V1__defect_init.sql`。

## 四、错误契约

- 非法状态跃迁：HTTP 409，信封 `errorCode=M11_STATE_ILLEGAL`。
- 外部同步配置缺失、未启用或不完整：HTTP 409，信封 `errorCode=M11_EXTERNAL_CONFIG_MISSING`。
- 来源或缺陷不存在：沿用业务码 `1004`。

状态机使用 backend 内核通用 sealed `StateMachine<S>`；不新增未裁的 Outbox 表。

## 五、构建

```bash
cd hermitix-orbit
export JAVA_HOME="$HOME/.jdks/jdk-25.0.5+8"
./mvnw -B -pl app/modules/defect -am test
```

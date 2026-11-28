# open-integration（M05 开放集成域）

> 全平台 19 域重构的**第一块「目标态样板砖」**——本模块的目录结构、命名、SQL 键引用、
> 权限声明与测试写法，就是后续 18 个域的复制模板。**结构清晰度优先于功能数量**。

开放集成域：对外开放客户端密钥（API Key）的签发与吊销、Webhook 事件订阅与投递流水、
外部系统连接配置，以及平台可订阅事件的只读目录。

- **现状**：本域 0 表 0 端点，本模块为**纯新建**，不改动任何既有模块。
- **归属**：M05 开放集成（见 `docs/03_领域设计/60_F6_集成与横切/M05_开放集成/域册-开放集成-v1.md`）。

---

## 一、端点清单（14 条）

路径与权限码**已冻结**，与目标态文档逐条对应。

| 方法 | 路径 | 权限码 | 动作 |
|---|---|---|---|
| GET | `/api/v1/open/api-keys` | `open:api-key:manage` | 密钥列表（secret 遮罩） |
| POST | `/api/v1/open/api-keys` | `open:api-key:manage` | 签发密钥（**明文 secret 只此一次**） |
| DELETE | `/api/v1/open/api-keys/{id}` | `open:api-key:manage` | 吊销；带 `rotate=true` 则为**轮换**（签发新键＋旧键置 deprecated） |
| GET | `/api/v1/open/webhooks` | `open:webhook:manage` | 订阅列表 |
| POST | `/api/v1/open/webhooks` | `open:webhook:manage` | 创建订阅（**明文 secret 只此一次**） |
| PUT | `/api/v1/open/webhooks/{id}` | `open:webhook:manage` | 更新订阅（只改请求体里出现的字段） |
| DELETE | `/api/v1/open/webhooks/{id}` | `open:webhook:manage` | 删除订阅（连带清其投递流水） |
| GET | `/api/v1/open/webhooks/{id}/deliveries` | `open:webhook:view` | 投递日志（服务端分页） |
| GET | `/api/v1/open/connectors` | `open:connector:manage` | 连接器列表（配置敏感键脱敏） |
| POST | `/api/v1/open/connectors` | `open:connector:manage` | 创建连接器 |
| PUT | `/api/v1/open/connectors/{id}` | `open:connector:manage` | 更新连接器（只改请求体里出现的字段） |
| DELETE | `/api/v1/open/connectors/{id}` | `open:connector:manage` | 删除连接器 |
| POST | `/api/v1/open/connectors/{id}/test` | `open:connector:manage` | 连通性测试（**只做本地体检，不发起真实外呼**） |
| GET | `/api/v1/open/event-schemas` | `open:event-schema:view` | 事件目录只读投影 |

> `GET /api/v1/system/openapi.json` 属内核 m1，**不在本模块实现**。

### 列表端点的返回形状：**三个配置类回裸数组，一个日志类回分页对象**

| 端点 | 形状 | 理由 |
|---|---|---|
| api-keys / webhooks / connectors | **裸数组**（`data` 即数组，取全量） | 页面在**客户端**做本地检索与分页（`DataTable` 的 `localFields`）——服务端只回一页的话，页面的「搜索」只搜得到那一页。同 notification 渠道列表口径。 |
| webhooks/{id}/deliveries | `{list, total, pageSize}` | 流水会随时间累积，走**服务端分页**（页面传 `pageNum`/`pageSize`）。 |
| event-schemas | **裸数组** | 它是「目录」不是资源集合，没有分页语义（同 notification 的 `/notification-events` 口径）。 |

**这个口径是模板级的**：后续域照此办理——「配置类列表全量 + 裸数组」与「日志类分页对象」两种形状，
不要混用；页面侧若改用服务端检索，前端须同步换成带 `total`/`onChange` 的分页配置。

---

## 二、权限码：运行期 ↔ 目标态文档的映射

运行期用**冒号式**权限码（平台 policy 引擎按此解析）。目标态文档用**下划线式**码，
两者是**同一件事的两套写法**，映射如下：

| 目标态文档权限点 | 运行期权限码 | 覆盖端点族 | 声明位置 |
|---|---|---|---|
| `m4_api_key_manage` | `open:api-key:manage` | api-keys 签发 / 列表 / 吊销 / 轮换 | `module.json` `permissions[]` |
| `m4_webhook_manage` | `open:webhook:manage` | webhooks CRUD | `module.json` `permissions[]` |
| `m4_webhook_read` | `open:webhook:view` | webhook 投递日志 | `module.json` `permissions[]` |
| `m4_connector_manage` | `open:connector:manage` | connectors CRUD / test | `module.json` `permissions[]` |
| `m4_event_schema_read` | `open:event-schema:view` | event-schemas 只读投影 | `module.json` `permissions[]` |
| （无对应文档码） | `open:view` | **菜单可见性**（type=MENU） | `module.json` `permissions[]` |

**关于 `open:view`（已知偏差，主理人已确认）**：目标态文档只列 5 个权限点，
本模块声明 **6** 个——多出的 `open:view` 是**平台约定**：菜单必须挂一个 `type=MENU` 的权限码，
否则菜单对谁可见无从判定（`notification` / `audit` 等模块同样有这类「菜单可见性码」）。

**`roleGrants` 三档**（同 notification 模块写法）：

| 角色 | 授权 |
|---|---|
| `VIEWER` | `open:event-schema:view`、`open:webhook:view`（只读面） |
| `CONTRIBUTOR` | `VIEWER` 全部 ＋ `open:view`、`open:webhook:manage`、`open:connector:manage` |
| `MAINTAINER` | `CONTRIBUTOR` 全部 ＋ `open:api-key:manage`（**签发对外密钥是高危动作，只给维护者**） |

---

## 三、表清单（4 张）

表名一律 `m05_` 前缀（目标态命名规则「目标表一律 mNN_ 两位口径」）。

| 表 | 职责 | 关键约束 |
|---|---|---|
| `m05_api_key` | 对外客户端密钥 | `uk_m05_api_key_name (name)`；**只存 SHA-256 哈希**，明文仅签发响应一次；状态 `active`/`deprecated`/`revoked`；记录最近调用时间 |
| `m05_webhook_subscription` | Webhook 事件订阅 | `uk_m05_webhook_subscription_event_url (event_key, url)`；事件类型集合规范化后落库；**只存哈希**；`name` 标签（不进唯一键）；`enabled` 启停 |
| `m05_webhook_delivery` | 投递流水 | `idx_m05_webhook_delivery_status_created (status, create_time)` 供**重投扫描**；含重试次数、请求/响应摘要、HTTP 状态码、耗时 ms |
| `m05_connector` | 外部系统连接配置 | `uk_m05_connector_type (type)`（契约「uk_类型」）；类型 / 名称 / 端点 URL / 配置 JSON / `enabled` 启停 |

**主键**：ULID `char(26)`（横切表族与数据规约 §3.1「新表用 ULID」）。
带来两个后果，本模块内已消化（**后续 18 个域照此办理**）：

1. **主键由应用侧生成**（`OpenIds.next()`），故插入走 `ctx.db.execute(...)` 显式写 `id` 列，
   不能依赖 `ctx.db.insert(...)` 返回的自增值（无自增列时它恒为 `0`）。
2. **ULID 是 26 位字符串，不是数字** ⇒ `ctx.pathId("id")` 用不上（它只认数字），
   路径 id 由 `OpenSupport.pathId(ctx)` 取出并校验形态，非法即回 `1001`。
   **前端侧同此**：`types.ts` 的 `id` 字段是 `string` 而**不是** `number`——
   写成 number 会让「id 与 id 比较」恒不等（旋转/测试按钮的 loading 态就永远不亮）。

**唯一键的两处口径**（都与目标态文档逐条核对过）：

- `m05_connector` 的唯一键是**类型一列**（域册 §三 `uk_类型`）——同类型只允许一条连接配置，
  再配一条要么改这一条、要么换类型。名称只是展示标签，**不进唯一键**，故允许重名。
- `m05_webhook_subscription` 的唯一键是**「（事件类型, URL）」**。事件类型是**集合列**，
  无法直接进复合唯一键（utf8mb4 变长列会顶破 InnoDB 3072 字节索引上限），故落库时另存
  `event_key`（集合的 SHA-256）参与唯一键，**「同一事件类型不得对同一 URL 订阅两次」由应用层
  逐集合比对**（`open.webhook.listEventTypesByUrl`）。

**「空事件集合＝订阅全部事件」**（同 notification 渠道「不选＝收全部」口径）：
空数组不是「没填」，而是「这一地址收所有事件」；它与同一 URL 下任何一条具体订阅都冲突
（全部 ⊇ 具体 ⇒ 那个具体事件会被投两遍）。

**时间字段**沿用平台既有命名（`create_time` / `update_time` `datetime(6)`），
**不**用目标态文档的 `created_at` / `updated_at`——任务约定「时间字段用平台既有命名风格」。

**零外键**：平台 DDL 一贯零 FK／REFERENCES，关系按 id 在应用层 join。本模块两处引用都是
**弱生命周期绑定**（投递流水由投递器事后写入，不与订阅创建同事务），按横切规约 §3.2 判据走
→「仅 `idx_` 索引 + 应用层写前校验」。

---

## 四、请求体与响应体的字段口径（前后端对齐表）

**这一节是模板级的**：字段名由后端定，前端按此消费；后续域沿用同一套命名习惯，
不要一个模块一种叫法。

| 端点 | 请求体键 | 响应字段 |
|---|---|---|
| api-keys（POST） | `name`（必填）、`scopes`（**收但不落库**，见下） | `id` `name` `secret`（仅此一次）`secretPrefix` `maskedSecret` `status` `createTime` |
| api-keys/{id}（DELETE） | `rotate`（true＝轮换；查询串亦可）、`name`（轮换时的新名，可选） | `id` `name` `status`；轮换时另有顶层 `secret` 与 `newKey` |
| webhooks（POST/PUT） | `name`（必填）`url`（必填）`events`（数组，**空＝订阅全部**）`enabled` | `id` `name` `url` `events`（数组）`maskedSecret` `enabled` `createTime`/`updateTime` |
| webhooks/{id}/deliveries（GET） | `pageNum` `pageSize` | `list[]`：`id` `subscriptionId` `eventType` `status` `attempt` `httpStatus` `latencyMs` `createdAt` `errorMessage` |
| connectors（POST/PUT） | `type`（必填）`name`（必填）`endpoint`（必填）`config`（对象）`enabled` | `id` `type` `name` `endpoint` `enabled` `createTime`/`updateTime` |
| connectors/{id}/test（POST） | — | `ok` `message` `checks[]` `request` `probed` `note` |
| event-schemas（GET） | — | 裸数组：`code` `label` |

**几个容易记错的点**：

- **`attempt` 是「第几次尝试」（1 起）**，而库列 `retry_count` 是「重试次数」（0 起），两者差一。
  SQL 里写的是 `retry_count + 1 as "attempt"`——否则页面会显示「首次投递＝尝试 0 次」。
- **`events` 在响应里是数组**，在库里是规范化后的逗号串（`event_types`），由处理器拆开。
- **`enabled` 对外一律布尔**（库里是 `tinyint` 0/1），页面直接拿它渲染开关。
- **`scopes`（权限范围）当前不落库**：冻结契约的密钥表只列了名称/哈希/状态/最近调用，
  而给密钥划范围要动鉴权链路，不是本模块一张表能定的。故**照收不误**（不报错），
  并在响应里回 `scopesApplied: false` + 一句说明，让调用方看得见「填了但没被采纳」，
  而不是误以为限制已生效（那比报错更危险）。

---

## 五、与既有模块的依赖（`requires`）

**`requires: []`——本模块不依赖任何既有模块。** 依据：

- 本模块**不 import 任何其它插件的类**，故无「硬依赖」可言（`requires` 的语义是
  「缺了它我没法跑」，见 `PluginManifest.requires`）。
- 事件目录是**各模块事件声明的只读投影**，但平台没有「事件注册表」这张表——
  事件名是插件之间的字符串约定，内核只投递不解释语义。故本模块自带一份清单
  （`OpenEvents.DEFAULTS`），并支持 `sys_config` 的 `open.events` 键外置覆盖
  （同 notification 的 `notification.events` 口径）：新插件发布新事件后，运维改配置即可，
  不必等本模块发版。
- 与目标态文档里 M05↔M10 的「只引不定」关系，属**后续域间联动**，不在本模块落地。

---

## 六、目录结构（后续 18 个域照此复制）

```
app/modules/open-integration/
├── pom.xml                     # 源码根＝模块目录；resources 含 module.json / db/** / sql/**
├── module.json                  # 清单：权限 / 菜单 / 前端路由 / 接口路由
├── README.md                    # 本文件
├── com/bb_docs/hermitix/orbit/openintegration/
│   ├── OpenIds.java             # ULID 主键生成（时间有序、同毫秒内单调）
│   ├── OpenSupport.java         # 路径 id 解析、secret 生成与哈希、敏感值遮罩、事件集合规范化
│   ├── OpenEvents.java          # 事件目录（内置清单 + sys_config 覆盖）
│   ├── ApiKeyList/Issue/Revoke.java
│   ├── WebhookList/Create/Update/Delete/DeliveryList.java
│   ├── ConnectorList/Create/Update/Delete/Test.java
│   └── EventSchemaList.java
├── db/migration/V1__init.sql    # 本域建表（Flyway 单史）
├── sql/open-integration.sql     # SQL 目录：处理器只按 key 引用，源码里无 SQL 字面量
├── frontend/src/                # 插件前端页面（m05-frontend 工位交付，key 与 module.json 对齐）
└── src/test/java/com/bb_docs/hermitix/orbit/openintegration/
    ├── OpenTestBase.java        # 真 H2（MySQL 模式）+ 真 SQL 目录 + 真 DDL
    ├── ApiKeyTests / WebhookTests / ConnectorTests / EventSchemaTests
    ├── ManifestTests            # 清单 ⇄ 实现一致性
    └── PluginLoadTests          # 真 PluginRuntime 装载本模块目录
```

**为什么源码根＝模块目录**（同既有模块）：模块可整目录搬进 `PLUGIN_DIR` 即成插件。
**为什么测试另放 `src/test/java`**：源码根含 `src/` 会让测试源码被主编译当作主源码编一遍，
故主编译显式排除 `src/**`（见 `pom.xml`）。

---

## 七、几条不可省的约束（换域时一并带走）

1. **secret 明文只此一次**：签发/轮换响应里给一次明文，之后任何读口都取不回（库里只存 SHA-256）。
   读取侧一律给前缀与遮罩串。
2. **不要用 bcrypt 存 API 密钥**：bcrypt 是给**人选的低熵口令**用的（慢哈希拖慢字典攻击）；
   API 密钥是 256 位随机数，没有字典可攻，而这里需要「按哈希反查那一行」，bcrypt 的随机盐做不到。
   故用 SHA-256。
3. **连接器连通性测试不得真发外呼**：平台级管理域若能对任意地址发起请求，就成了任意地址探测器
   （可探内网端口、可当 SSRF 跳板）。故该端点只做本地配置体检并**回显将要发起的请求形态**。
4. **零外键 ⇒ 删父要连带清子**：删订阅一并清其投递流水（同 notification 删渠道清订阅规则的口径）。
5. **SQL 一律走目录**：源码里不出现 SQL 字面体，一律 `ctx.sql("open.<key>")`。
6. **清单 ⇄ 实现必须一致**：`ManifestTests` 钉住「`api[]` 的每个 handler 都存在且实现 `ApiHandler`、
   路由权限码都在 `permissions[]` 里声明过、三个前端路由 key 逐字一致」——
   装载失败是**整个插件**不生效（菜单与路由全消失）的事故，单元测试直调处理器是发现不了的。
7. **「填了但没落库」的字段要说出来**：像 `scopes` 这种契约未含的输入项，照收不误但要在响应里
   明说没生效——静默丢弃会让调用方误以为限制已生效。
8. **新模块必须在 `app/backend/pom.xml` 三处登记**（缺一不可，症状都见过了）：
   ① build-helper `<sources>` 加一行 `<source>…/app/modules/<id></source>`——否则 handler 类不在后端
     测试 classpath，契约测试的测试服务器直接 404（lifecycle 漏登记曾被揭出，2026-11-23；
     open-integration 复现一次，2026-11-28：契约缺 8 条 `/api/v1/open/**` 路径）；
   ② 编译插件 `<excludes>` 加 `<exclude>src/**</exclude>`——本模块起了「模块自带测试源码」的头，
     backend 主编译会把插件源码根下的 `src/**` 当主源码编（junit 不在主 classpath → 编译红）；
   ③ shade 过滤器加 `<exclude>com/bb_docs/hermitix/orbit/<pkg>/**</exclude>`——插件类不进宿主 fat jar，
     否则父优先类加载让「增量发布」是假的（改插件 jar 不生效）。
   另：聚合器 `hermitix-orbit/pom.xml` 的 `<modules>` 也要登记，否则 reactor 根本不构建这个模块。

---

## 八、两个会咬人的坑（后续 18 个域照此办理）

1. **`updateHead` 这类「片段语句」的行尾空格是语义的一部分**：
   `update m05_webhook_subscription set` 末尾那个空格，把 `set` 与后续片段隔开；
   丢了会拼成 `setenabled = ?`（SQL 语法错，报错点离病因很远）。编辑器容易顺手去掉它，
   故 SQL 目录里已显式注明，**改完 SQL 目录务必跑一次测试**。
2. **H2 嵌入式模式的真实库文件是 `<路径>.mv.db`**，不是 `<路径>`：
   测试夹具若只删后者，等于没删——上一轮的旧表结构会被本轮的 `create table if not exists` 沿用，
   于是迁移改了表结构时，测试会拿着**旧表**跑出一堆看不懂的报错（如「Column not found」）。
   `OpenTestBase.deleteDatabaseFiles(...)` 把 `.mv.db` / `.trace.db` / `.lock.db` 一并清掉。

---

## 九、怎么跑

```bash
cd hermitix-orbit
export JAVA_HOME="/c/Users/aspinacher/.jdks/jdk-25.0.5+8"
./mvnw -pl app/modules/open-integration -am test
```

（`-am` 必须带：否则父件 `hermitix-orbit` jar 解析失败。）

> **注意**：聚合器 `hermitix-orbit/pom.xml` 目前**尚未登记**本模块（`<module>` 列表里没有
> `app/modules/open-integration`），故上面这条命令会报「Could not find the selected project in the reactor」。
> 聚合器由**主理人**统一登记（各域自行往里加 `<module>` 会相互冲突）；登记后本命令即可直接跑。
> 在此之前可用 `./mvnw -f app/modules/open-integration/pom.xml test` 单独跑本模块（父件从本地 `relativePath` 解析）。

---
name: hermitix-orbit-sql-pitfalls
description: 写/改 hermitix-orbit SQL 的全部坑（合一）：MySQL 可移植性（1093 子查询/保留字/别用||/时间列读回）+ SQL 目录四个坑（同源撞名静默覆盖、占位符逐条核、归属进 WHERE、单条判据看 pathVars、删死 key 须全仓文本匹配）+ MySQL SET 求值顺序（软删改名要先落旧值）
metadata: 
  node_type: memory
  type: project
  originSessionId: 7516f820-5102-4ea7-9bed-650dad21f1c2
  modified: 2026-11-04T10:48:37.893Z
---

SQL 全部外置在 `sql/*.sql`，代码按 key 引用（`SqlCatalog`），**单文件双方言、SQLite 与 MySQL 都要能跑**。
SQLite 宽松，会把只在 MySQL 报错的问题藏起来——本地 `mvn test` 与 `api_smoke`（都走 SQLite）**发现不了**。

## 一、MySQL 可移植性

- **子查询别引用被更新的目标表**：`update X … where id = (select … from X …)` → MySQL `1093 You can't specify
  target table 'X' for update in FROM clause`（SQLite 照跑）。改「先 select 候选 id，再 `update … where id = ?` 复核」。
- **列名/表名撞保留字**（如 `` `system` ``、`external`）：建表阶段就语法错、**应用起不来、容器一直重启**。一律加反引号（两侧都认）。
- **字符串拼接别用 `||`**：SQLite 是拼接、**MySQL 默认逻辑或**，强制转 DOUBLE → `Data truncation`。一律用 `concat(a, b, c)`。
- **读回时间列别直接比字符串**：MySQL `datetime(6)` 经 JDBC 回 `LocalDateTime`（`toString` 带 `T`），SQLite 是带空格字符串。
  读回统一经 `Timestamps.canonical(Object)` 规范化。
- **建表脚本解析极简**（按 `;` 切、丢 `--` 行），**字符串字面量里不能出现裸 `;`**。

## 二、SQL 目录（`sql/*.sql`）的坑

1. **同源同名 key 会静默覆盖**。`PluginRuntime.loadSqlCatalog` 给当前方言文件传 `override=true`（方言分层的有意设计），
   于是**同一文件里写两条同名 key，后一条直接覆盖前一条，不报错**。事故（S-162）：`chaos.sql` 里
   `faultTemplate.insert` 出现两条，前一条是伪装成 insert 的 SELECT → 真 INSERT 被覆盖、另五个 key 整段丢失，
   现象却是 `SQL 未登记：…existsByType`——**报的是另一个 key，容易往错方向查**。
   **改完目录先机械核对**（别肉眼）：
   `python -c "import re,sys;from collections import Counter;b=re.split(r'^--\s*name:\s*(\S+)',open('x.sql',encoding='utf-8').read(),flags=re.M);k=b[1::2];print(Counter(k))"`
2. **占位符与实参必须逐条核**。JDBC 不提前报「参数个数不符」，运行时才炸（S-162 同时踩 12 对 11、1 对 2 两处）。
3. **归属校验写进 WHERE，别在 Java 侧比对象**。`row.get("project_id").equals(ctx.requireProjectId())` 会误判——
   JDBC 取回 `bigint` 是 `Long`、SQLite 可能给 `Integer`，而 `requireProjectId()` 返回基本类型 `long`；
   值同类型不同时 `equals` 为 false → 合法请求被 1003 拒。**对写法**：`where id = ? and project_id = ?`，
   `int n = ctx.db.execute(...)`，`n == 0` → 1003。（`ctx.db.tx()` 里用 `int[] box` 捕获返回值可行。）
4. **判「单条操作」看 pathVars，不看 URL 形状**：`ctx.request.pathVars.get("id") != null`
   （`path.matches(".*/\\d+$")` 在 query string / 尾斜杠上失准；单测只设 pathVars 时正则判不出 id，
   会把 PUT 当 POST 走到 create、凭空多插一行）。
5. **删「死」key 前必须全仓文本匹配，不能只看 `sql("…")` 字面量**。目录 key 有三类**间接引用**，
   按 `sql("x")` 扫会全被误判为死：
   - Java 里的字符串清单：`ScenarioDuplicate.COPY_KEYS`（12 个 `duplicate.*`）、`PhaseChecklist.DEFAULTS`（`checklist.stat.*`）；
   - `plugin.json` 的 `dashboard[].sql` 字段（`*.dashboard.*` 全在这里声明）；
   - 包装方法透传：`PolicyEngine.ctxSql(key)`、`DashboardRoutes.SqlCatalog.sql(sb.toString())`。
   **正确判据**＝全仓文本（java/json/ts/yaml/md…）里出现该 key 的**完整字面量**即算活；再逐条核无
   `"前缀." + 变量` 式动态拼接。S-38 实测：1088 key 里真死 **13** 个（只按 `sql("…")` 扫会误报 **48** 个）。

## 三、MySQL `SET` 从左到右求值，读到的是已更新的值

Oracle 相反（同一 SET 里始终读旧值）——**没有报错、没有警告**，只让审计字段悄悄记错。
软删要把唯一字段改名释放键、同时把**原名**留进 `description` 备查时：

```
1  CPU#deleted-1  desc [原类型：CPU#deleted-1]   ← 写反了（名字在前）
2  CPU#deleted-2  desc [原类型：CPU]             ← 先写 description 再改名字段 ✓
```

**一条 SET 里，被依赖的列放后面、引用别人的列放前面**，并在注释点明「顺序不能反」。
SQLite 不吃这套语义差异，**只在 MySQL 现形**——验它必须打容器，单测全绿不算。

**同一族**：软删不改唯一字段 → 「删过的名再也用不了」，用户拿到泄漏内部键名的 `1007 Duplicate entry`。
修法：唯一键加 `is_deleted` ＋ 软删时唯一字段改 `<name>#deleted-<id>`。

## 改完 SQL 怎么验

涉及 UPDATE/DELETE、MySQL 特有语法、读回时间列的：**重建容器再冒烟**——
`tools/bin/hermitix-orbit-tool.exe deploy` → `… api_smoke --base http://localhost:8080`。
现象像「SQL / 列不存在」时，**先证明部署物是什么**（掏 jar 看里面那份），再动源码：见 [[hermitix-orbit-verify-deployed-artifact]]。

关联：[[hermitix-orbit-data-stack]]、[[hermitix-orbit-verify-deployed-artifact]]、[[hermitix-orbit-build-env]]。

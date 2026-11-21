---
name: hermitix-orbit-verify-deployed-artifact
description: "验 hermitix-orbit 改动必须认清「跑着的那一份」合一：后端看容器里那份插件 jar（不是工作区源码）、前端看 jar 里那份 assets（build 完必须重打包+重启）、数据库 DDL 加了列老库不补（要 down -v）；附「首页挂掉」四步实测法"
metadata:
  node_type: memory
  type: feedback
---

改 hermitix-orbit 的代码，**验证必须认清「跑着的那一份」**——三种产物各自有一个「你以为改了、其实没改」的坑。

## 一、后端：源码 ≠ 容器

**Why（S-162）**：排查「SQL 未登记」时我从工作区源码下手，但容器里 `/app/modules/chaos.jar` 里的
`sql/chaos.sql` 与工作区并非同步（那次是真·构建滞后）。

**How to apply**：现象像「SQL / 列不存在」时，**先证明部署物是什么**再动源码：
`docker cp hermitix-orbit-app-1:/app/modules/chaos.jar target/`，再用 `zipfile` 读条目、`re.findall(r'^--\s*name:\s*(\S+)')`
对照 **jar 内的 key 列表**（一眼看出「少了哪几个 key / 哪条被覆盖」），而不是读工作区文件。
判定接口是否真通：**`curl` 打容器**，别看代码推断。顺带：插件前端自己打无前缀路径是对的
（宿主 `projectHttp` 自动加前缀，自己拼反而二次前缀）。

## 二、DDL 改了，库不会自己跟上

建表脚本是 `create table if not exists`——**加列后再 deploy，老库不补列**，运行期报 `Unknown column 'creator' …`。
重构期口径（S-91）是**改 DDL → 库重建**（`docker compose down --volumes`），不是 `ALTER TABLE`。
**这是破坏性动作，先问过再做**；`deploy` 的 `--force-recreate` 也不删 MySQL 具名卷 `hermitix-orbit-db`。

## 三、前端：`npm run build` 不会热替换

已在跑的服务提供的是 **jar 里那份打包时的 assets**——build 完直接刷新，看到的还是旧代码，
会误判「修复无效」。历史上连踩两次（先看到修复生效、撤掉修复页面仍正常），差点得出「缺陷不存在」。
**正确顺序与两条关键更正见专篇 [[hermitix-orbit-static-asset-staleness]]**（同族，此处不重复）。

## 附一：「首页页面挂掉了」类报告，先实测再动手

**Why**：2026-10-31 用户这么报一句，逐项实测后**首页其实是好的**（`GET /` 200、HTML 含 `#root`、
入口 JS 200、浏览器渲染出登录页零报错）。最终确认他指的是别处。

**How to apply**（按序查，一分钟定位）：
```bash
curl -s -o /dev/null -w "%{http_code}\n" http://localhost:8080/       # 1 入口
curl -s http://localhost:8080/ | grep -o 'assets/[^"]*\.js'           # 2 引用的资源名
curl -sI http://localhost:8080/assets/index-xxx.js                    # 3 资源是否 404/0 字节
docker compose logs app --tail 200 | grep -iE 'error|exception'       # 4 后端异常
```
再用 Playwright 开一次（`pageerror` / `console error` / `requestfailed`），**登录前 + 登录后各看一次**——
「首页」未登录时是登录页、登录后才是工作台，挂点完全不同。
**查完仍复现不了，就把实测结果摆出来问具体现象**（白屏？报错文案？traceId？哪个 URL？），不要继续瞎改。

## 附二：报缺陷的同时，也查「设计有、实现零」的既有缺口

同那次排查发现 `GET /api/v1/me/summary` **404 且全仓前后端零引用**（设计册 07 §六B / 02 册都列了目标态，
代码从未实现）——属 S-76「端点↔页面双向配对」查出的缺口，无用户影响，登记为 S-165 随 S-79 一并做。

关联：[[hermitix-orbit-build-env]]（deploy / 卷的坑）、[[hermitix-orbit-sql-pitfalls]]、[[hermitix-orbit-frontend-verification]]、
[[working-honesty-and-hygiene]]（验证记录不许写「绿」而没真跑）。

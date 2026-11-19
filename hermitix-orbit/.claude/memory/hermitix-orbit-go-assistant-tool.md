---
name: hermitix-orbit-go-assistant-tool
description: "hermitix-orbit-tool（Go 版辅助工具，已迁到 tools/hermitix-orbit-tool/，二进制入库）：定位、任务覆盖、General 化三层、高频踩坑"
metadata:
  node_type: memory
  type: project
---

`hermitix-orbit-tool` 是 `python tools/scripts/run_tool.py --task <x>` 的**替代者**，直接承担两个场景：
**辅助大模型开发**（`llm-context`）与**对项目做功能测试**（`smoke` / `api_smoke` / `browser_smoke`）。

- **代码**：`tools/hermitix-orbit-tool/`（module `hermitix-orbit/tool`，纯标准库）。产物 `tools/bin/hermitix-orbit-tool.exe` **入库**。
- **Go 环境**：`C:/Users/aspinacher/sdk/go1.27.1/bin`（不在 PATH，见 CLAUDE.md 第 26 条）。
  改源码后重编：`cd tools/hermitix-orbit-tool && go build -o ../bin/hermitix-orbit-tool.exe ./cmd/hermitix-orbit-tool`。
- **任务**：Go 侧约 20 个；Python 已全量退役（T-20 五切片，2026-11-14）：命令面=hermitix-orbit-tool 单一入口；tools/fixtures/*.yaml 数据仍为 Go 固件；三域断言概念重写为 Go 检查在册 T-23。
  其中 `design_view` 是**方案可视化**任务：把 `08_设计文档/26_业务场景设计.md` + `plugin.json` + `schema` + 宿主路由
  渲染成**自包含、离线、可交互的 HTML** → `target/design-view/index.html`（场景导航/接口/表/原文/搜索）。
- **通用化三层**（换项目不改源码）：① `config/` 分层 + Profile；② `fixtures/`（测试数据与代码分离，
  Go / Python 两套有交叉比对测试防漂移）；③ `config.Project`（插件目录可配，空=无插件机制则优雅降级）+ `config.Compliance`。

**高频踩坑**（省得再踩）：
- **别用 `--help` 试探任务参数**：`<task> --help` 里的 `--help` 会被忽略后**照常执行任务**——曾误触发 `deploy`、`lab_down`。
  有副作用的命令先看清再跑；删共享状态（容器/数据卷/远程）前先 `docker ps` / grep 确认。
- 「预期失败」的探测**不能断言 `code=0`**（连错密码、答错验证码、LDAP 失败、部门有人时删、移动成环…）：取 `code` 后按真值判。
- 服务全插件装载 30–40s，`smoke.waitSec` 默认 90s；端口 18080 常被占，用 `--smoke.defaultPort=18088` 避开。
- 迭代 CRUD 是**内核**路由 `/api/v1/projects/{slug}/iterations`（**不带** workType）；插件的 `/{slug}/{workType}/iterations` 只作筛选用。
- 多个接口的 `data` 是**裸数组**（非 `{list:…}`）；`curl`/PowerShell 在中文 Windows 发 JSON 易触发「非法 UTF-8」，用 Go 客户端最稳。
- 同一文件同时用 `net/http` 与 `pkg/http` 要起别名；Go 续行符必须在行尾；正则含反引号不能写原生字符串。
- Go 结构体里 `var s []T` 未初始化 → `json.Marshal` 出 `null`（不是 `[]`），内嵌到 HTML 后前端 `s.length` 即崩；显式给 `[]T{}`。

关联：[[hermitix-orbit-build-env]]、[[hermitix-orbit-plugin-system]]、[[working-honesty-and-hygiene]]。
设计见 `docs/05_开发指南/06_工具链配置.md`、`docs/08_设计文档/06_跨语言重构.md`。

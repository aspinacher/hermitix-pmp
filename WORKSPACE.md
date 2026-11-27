# hermitix-pmp 工作区（monorepo）

> 本仓库自 2026-11-20 起为 **monorepo**：五项目按当前目录结构整体入库（hermitix-orbit / hermitix-mock / hermitix-kit / hermitix-seed / hermitix-load + docs/）。
> 各项目自身的 .gitignore 继续在子目录内生效（构建产物 / 运行数据不入库）。

## 五项目一览

| 目录 | 说明 | 历史归档 |
|---|---|---|
| hermitix-orbit | 平台本体（Java 25 内核 + 15 业务插件（17 目录，rbac/policy 内嵌）+ 前端 + Go 工具链） | D:/workspace/git-archive/hermitix-orbit.git + https://gitee.com/aspinacher/hermitix.git |
| hermitix-mock | 挡板服务 | D:/workspace/git-archive/hermitix-mock.git（原远程 hermitsim.git 不可达） |
| hermitix-kit | kit 工具 | D:/workspace/git-archive/hermitix-kit.git（原无远程） |
| hermitix-seed | seed 服务 | D:/workspace/git-archive/hermitix-seed.git + https://gitee.com/aspinacher/hermitgen.git |
| hermitix-load | 压测引擎 | D:/workspace/git-archive/hermitix-load.git + https://gitee.com/aspinacher/hermitron.git |

## 同步周期

1. **波次 checkpoint**：每波全量验证绿后 push 本仓库；
2. **每日兜底**：计划任务每天 22:30 推送未推送提交（禁 force）；
3. 原五项目独立远程仅作历史归档，不再日常推送（如需继续用某项目仓，从归档恢复或 subtree 拆分）。

## 版本管理口径（2026-11-19 用户定）

- 只进**源码和文档**；构建产物 / 运行数据 / 大文件（>100MB）一律 .gitignore 前置排除；
- 各子目录的 .gitignore 继续生效（orbit: tools/bin, target, var；kit: bin, dist…）。

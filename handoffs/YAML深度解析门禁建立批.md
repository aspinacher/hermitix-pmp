# YAML 深度解析门禁建立批（yaml_audit）

- 日期：2026-12-06
- 类型：批次交接（门禁新增＋过程实录）

## 1. 交付

`tools/doclint/yaml_audit.py`（docs gate 第八步，双入口＋CI＋README 全挂）：

1. **compose 结构断言**：YAML 可解析、services⊇{mysql,kafka}、volumes 两个固定命名、**端口仅绑 127.0.0.1**、每服务 healthcheck 内建、required 变量≥9（全部 `${VAR:?required}` 形态）；
2. **CI 同构断言**：ci.yml 可解析、四 job 齐全、无空 step、env 含 PYTHONUTF8、**CI 与本地 verify-all.sh 门禁命令按工具文件名集合比对**（防再脱节——同 CI 对齐批的口径，但现在是机检不是人记）；
3. 依赖 PyYAML 隔离安装（`.tmp/pylibs`，bundled python 无内置），缺库显式提示安装命令并 exit 2（禁假绿）。

## 2. 实测

- 正跑 PASS；反向测试（毒化 compose 端口为 0.0.0.0＋删除 CI PYTHONUTF8）→ FAIL 2 处**双断言全捕获**；
- **门禁自举**：刚挂双入口未挂 CI 时，同构断言当场抓住 `local_only=[yaml_audit.py]`——补挂 CI 后 PASS。这个「门禁第一次运行就逮住自己的挂载缺口」是机检胜人记的直接证据。

## 3. 过程事故（如实记录，踩坑已按止损纪律换路）

初版用 `find_repo_root(start)`（从 `__file__` 逐级上跳，仓库其他门禁同款写法）——**在 execSync/pwsh 直跑场景进程挂起**（SIGTERM、零输出、status null），而同逻辑放别处正常、纯 dirname 链模拟 5 步收敛正常。连试 3 种隔离诊断（位置对照/二分法/最小复现）确认只与 `__file__` 相关后，按止损纪律换稳妥实现：**从 cwd 逐级上跳（上限 8 层，结构上杜绝死循环）**，脚本内留注记说明换路原因。根因未明——已记为待查项（疑与 execSync 子环境的 `__file__` 形态有关，不影响其他门禁因其调用方式不同）。

## 4. 门禁现状（docs gate 八步）

delivery_gate → anti_hardcode → handoff_numbering → handoff_index --check → dgate → standards_audit → requirement_quality → **yaml_audit（新）**；prototype gate 九步不变。本地双入口＋CI 三入口同步。


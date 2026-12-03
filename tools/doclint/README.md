# 文档门禁（doclint）

`dgate.py`＝**多层文档树的结构化门禁脚本**：D1～D8 全套判据覆盖 docs 六册文档树；handoffs/ 交接层**仅纳入 D1 引用存在性**（其编号连续性与索引新鲜度分别由 `handoff_numbering.py`／`handoff_index.py --check` 机检，handoffs 文件命名无版本后缀与全中文词干要求，不适用 D3/D4）；`product/design-docs/` 设计文档层同纳入 D1/D1b（D2–D8 为 docs/handoffs 专属规则，product 扁平文件与 mNN manifest 页码代号不适用，D8 对 product 层显式豁免防误报）；两个 `_doc-archive-*/README.md` 归档入口说明件纳入 D1 检查范围，其 `.md` 引用系归档内溯源叙述（含已删旧档指针），按出处型豁免（归档区禁改禁增，引用不可通过改文件消除，详见 dgate.py `ARCHIVE_ENTRIES` 注释）。它把「文档治理规则」里的判定式落成可执行检查，供本地与 CI 同源执行——**判据不能只写在文档里没人跑**。

## 怎么跑

```bash
cd <仓库根>
python tools/doclint/dgate.py
```

- 脚本自身位置推导仓库根（`Path(__file__).resolve().parents[2]`），**与当前工作目录无关**；
- 退出码非 0 即门禁不过（CI 阻断合并）；
- 无第三方依赖，只用标准库（Python 3.9+）。

## 判定式摘要

| 编号 | 判定内容 | 输出行 |
|---|---|---|
| **D1** | 链接与反引号指称的 `.md` 目标是否存在（断链检测，附指称白名单；docs、handoffs、product/design-docs 三层同检，归档入口说明件按出处型豁免；handoffs 层的示意/命令文本/同行示例词见豁免注释） | `D1 files=N (docs=N handoffs=N extra=N) linkrefs=N broken=N prov=N` |
| **D1b** | markdown 链接形态 `[text](target.md)` 的断链检测（与反引号指称并存期双形态计数） | 并入 D1 计数 |
| **D2** | 目录/文件命名分级规范（两位序号＋下划线＋四字中文目录、文件名全中文、版本后缀） | `D2 violations=N` |
| **D3** | 中文命名合规（无英文目录名、无驼峰、无下划线裸名等；docs 专属） | `D3 violations=N` |
| **D4** | 版本后缀缺失件（`README.md`／`域册总览.md` 等裁诀名豁免；docs 专属） | `D4 no-suffix=N [...]` |
| **D5** | 卫星规制在册内**重述**（有共享规制关键词却无引用标记；docs 专属） | `D5 violations=N` |
| **D6** | 旧路径被当作规格引用（归档区/原位 docs 指针；docs 专属） | `D6 suspects=N` |
| **D8** | 无下划线的旧编号裸前缀未登记（README/WORKSPACE/handoffs/product 层不受此条约束：product 层 mNN 为 manifest 页码代号，与 docs 旧编号命名不同构） | `D8 bare-prefix=N` |

任一 `violations`/`suspects`/`broken`/`bare-prefix` 非 0 即 **GATE: FAIL**。

## 与文档的关系

判定式的成文依据见 `docs/04_过程协作/10_平台门禁/门禁可执行化-v1.md`；本脚本是它的可执行形态。新增判定时**先改文档口径再改脚本**，两者不得分叉。

> 注：脚本在 `2026-11-28` 由工作区副本 `.task-memory/dgate-r17.py` 迁入本目录并改为路径无关，目的是让它能被 CI 拉取执行（`.task-memory/` 是 git 忽略目录，CI 上不存在）。工作区副本保留不动。

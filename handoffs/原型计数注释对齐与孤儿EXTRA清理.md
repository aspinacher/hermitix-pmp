# 交接文档 · 原型计数注释对齐＋孤儿 EXTRA 清理

## 1. 任务目标

用户「继续」指令下的文档卫生批次：机械盘点 manifest 域注释与 spec_f1..f6 docstring 中的页数口径，与 manifest 实际实数对齐；清除已删页遗留的孤儿 EXTRA 配置。不改变任何生成物与需求口径。

## 2. 完成范围

- `product/prototypes/tools/manifest.py`：四处域注释计数对齐实际——M01（22，含本轮前自误设的 20→22）、M10（11，m10-11-precision 增页后未同步）、M14（6，m14-05-engines 删页后未同步）、M17（11，m17-08-diag-cases 删页后未同步）。
- `product/prototypes/tools/spec_f1.py`：docstring「M01 平台壳与认证 20＋M02 5＋M03 1）26 物理页」→ **22＋5＋1＝28**（订正上一轮首页批次中沿陈旧注释误设的 20/26）。
- `product/prototypes/tools/spec_f3.py`：docstring「F3（M09/M10/M11/M16）23 页」→ **24 页**（m10-11 增页后未同步）。
- `product/prototypes/tools/spec_f5.py`：docstring「M14 7 页＋M17 12 页」「19 个物理页」→ **M14 6＋M17 11＝17 个物理页**（两页删除记录已在 page-layout-spec §5 持账，docstring 未跟进）；**删除孤儿 EXTRA 条目 `m17-08-diag-cases`**（2026-12-01 删页遗留，不在 manifest、无页面文件，属旧行为残留）。
- 复跑验证（见 §4）；生成物零变化（122 页 HTML／门户／索引／design-index 与清理前逐字节一致，git status 仅有 4 个工具文件改动）。

## 3. 关键改动与决策

- **问题定性**：M01 域注释自 m01-20（FR-M27）与 m01-21（FR-M28）两批起就已陈旧（记 19），上一轮首页批次我按「19→20」推进是沿错误锚点；本轮以 manifest 实际实数（22）为准订正，并连带修正同源陈旧的 M10/M14/M17 三处。
- **孤儿条目处置**：m17-08-diag-cases 的 EXTRA 为 2026-12-01「需求未支撑诊断用例对象」删页后的死配置。按实现纪律「删除不再使用的旧实现、不残留对旧行为的依赖」，整条删除而非保留注释。删除后 EXTRA 覆盖数 123→122，与物理页 1:1（build 校验 PHYS⊆EXTRA 与全渲染复跑均通过）。
- **边界**：docstring 与注释为签名性说明文字，不参与门禁期望值计算（门禁期望均由 manifest 实算）；本批不改任何页面内容，design-index/门户/spec_f2/f4/f6（计数已核实时）不动。

## 4. 验证方式及结果（命令＋真实输出）

```
$ python tools/build.py && python tools/verify_output.py && python tools/zero_drift.py
manifest 行数 127（物理页 122＋共页挂注 5）；EXTRA 覆盖 122
校验通过：122/122 物理页 EXTRA 全覆盖、links 可解析、试渲染无异常。
产后验收 PASS：pages/ 122 个物理页与 manifest 一致；死链 0；外网依赖 0；壳要件齐备；
pages-index.js 122 条；design-index.md 127 行。
零漂移指纹：126 文件，NONE（一致）

$ python tools/doclint/delivery_gate.py
DELIVERY_GATE: PASS docs=3 FR=29 IR=17 NFR=11 Q=15 tasks=42 milestones=6

$ git status --short（非未跟踪项）
 M product/prototypes/tools/manifest.py
 M product/prototypes/tools/spec_f1.py
 M product/prototypes/tools/spec_f3.py
 M product/prototypes/tools/spec_f5.py        ← 生成物零变化，仅 4 工具文件
```

## 5. 已知限制或风险

- 域注释计数为人工维护的签名性说明；本批已对齐，但后续增删页仍可能再次不同步——缓解：build 的 manifest 自检断言（行数）＋verify_output 的实算期望会拦截功能性漂移，注释漂移仅在文档盘点时暴露。
- spec_f2/f4/f6 的 docstring 计数本轮已核实正确（24／20／9），未改动。

## 6. 未完成事项

- Q-07/Q-10/Q-13/Q-14 收敛呈批仍待用户逐项决策（预检已就绪：`handoffs/Q-收敛呈批-执行预检.md`）。
- BASE-02 外部依赖 8 项申请单仍待甲方落实（阻塞垂直切片，口径不变）。

## 7. 后续接手所需上下文

- 页数唯一真源＝manifest 实算（当前 127 行/122 物理页，断言在 manifest.py 尾部）；注释/docstring 为说明文字。
- EXTRA 与物理页现已 1:1（122）；今后删页须同步删除 EXTRA 条目，增页须同步 manifest＋spec＋body 三件。
- 基线：本任务提交于 8d83dca 之后，分支 rewrite/from-scratch。
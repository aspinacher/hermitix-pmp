---
name: warnings-must-land-in-the-artifact-users-return-to
description: infer 的格式歧义只打 stdout——用户过几天回来 run 的是那个 draft 文件，看不到任何痕迹
metadata:
  type: feedback
---

**提示要落在用户会回来看的那个介质上，不是落在我当时看着的那个介质上。**

2026-11-11：我给 `infer auto` 加过格式歧义提示（打 stdout，docs/28 §34），
当时判定"已足够"。端到端走一遍"反推 → 产出"闭环时发现**文件层面是断的**：

```
$ hermitix-seed infer 样例.csv -o draft.groovy    # 0001,张三 ×3 行
行宽：11 字节
反推出 3 列：…（逗号被当成数据）
注意：该样例按「分隔文件（…2 列）」也能解释…   ← stdout，会滚过去
草稿已写入：draft.groovy
```

`draft.groovy` 里一字未提，是份看着完全合理的定长脚本。
用户**过几天回来 `run` 的是这个文件**——照它跑出来的产物与原始样例
格式完全不同。stdout 的提示救了当场在看屏幕的人，没救回头看文件的人。

**How to apply**：
- 判据一句话：**"用户下次面对这个产物时，还看得见这条信息吗？"**
  看不见就得写进产物本身（本例：写进草稿顶部的 `// ⚠️ 格式歧义` 注释，
  连重生成命令一起给）。
- 写成**注释**而非别的形式：不改解析行为、不破坏脚本可加载
  （实测带注草稿仍能 `check`/`run`）。
- 注意**时序**：`fixed()` 自己调 `writeIfRequested` 写盘，所以歧义必须在
  写盘之前算出来。我第一版想把歧义记在字段里、由外层在 `fixed()` 返回后填——
  实测字段永远是 null（盘都写完了才填）。**落盘点在谁手里，计算点就得在它之前。**
- 只对**自动判别**提示：显式 `--type fixed` 的用户已经表态，
  别再怀疑一遍，也别往他点名要的文件里塞注。

相关：[[self-description-must-match-behavior]]、
[[silent-failure-has-three-doors-not-two]]、
[[registered-gap-needs-new-symptom-treatment]]

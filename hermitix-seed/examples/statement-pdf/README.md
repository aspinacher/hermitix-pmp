# 多行分组对账单（一客户多笔一份）

```bash
cd ../../ && hx run examples/statement-pdf/scripts/对账单.groovy -w examples/statement-pdf
```

看点：`groupBy: "custNo"` 先把行**按组分批缓冲**，close 时按组输出——一个客户一页
（抬头/明细表/合计行/防伪二维码/图章位/脚给）。本例 6 行两个客户 → 2 页。

custom 闭包 `f.rowIndex()` 做「按行分桶」（声明式做不到的分组造数）。

⚠️ 两个真实边界：① 默认字体只支持 ASCII（中文需 `font:`）；② 分组即缓冲全量行，非流式。
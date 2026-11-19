// 多行分组对账单（docs/31 #20 残留项、docs/32 MDU-8 顺延）：
// 一个客户的多笔交易合成**一份** PDF——先按 groupBy 缓冲分组，close 时按组输出。
// 每组含：标题/账户抬头/明细表/合计行/防伪二维码/图章位/脚注。
//
// ⚠️ 两个真实边界（产品口径，不是示例偷懒）：
//   1) 默认字体 Helvetica 只支持 ASCII——中文 title/sealText/字段名需配 font(.ttf/.otf)；
//      本示例因此全用 ASCII（配了 font 即可写中文）。
//   2) 分组语义即「缓冲全量行」（要知道每组收尾），非流式端。
dataset("对账单") {
    rows 6
    // custom 按行号分到两个客户（声明式做不到的「按行分桶」）
    field "custNo", type: "custom", generate: { f -> f.rowIndex() < 3 ? "C0001" : "C0002" }
    field "tradeDate", type: "date", from: "2026-01-01", to: "2026-01-31",
        format: "yyyy-MM-dd"
    field "amount", type: "decimal", min: "100.00", max: "999.99", scale: 2
    output "statements", sink: "statement-group-pdf",
        path: "statements.pdf",
        groupBy: "custNo",
        title: "ACCOUNT STATEMENT",
        footer: "FOR TESTING ONLY",
        seal: true, sealText: "SEAL"
}
// Excel 输出（docs/19 §2）：流式导出，百万行不爆内存。
// 单元格按值的逻辑类型落（数字/日期/文本）；元数据时间戳固定 → 两次跑出的 xlsx 逐字节一致。
dataset("客户") {
    rows 3
    field "custNo", type: "seq", prefix: "C", width: 4
    field "openDate", type: "date", from: "2026-01-01", to: "2026-01-31",
        format: "yyyy-MM-dd"
    field "amount", type: "decimal", min: "100.00", max: "999.99", scale: 2
    output "Sheet1", sink: "excel", path: "客户.xlsx", sheet: "客户明细"
}
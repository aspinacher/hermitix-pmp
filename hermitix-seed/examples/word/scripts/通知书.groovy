// Word 模板填充（docs/31 #21、docs/32 MDU-9）：行方给一份 .docx 模板，
// 用 ${字段} 占位，逐行填出每行一份通知书。
// 模板（scripts/模板.docx）由 tools/gen/MakeWordTemplate.java 一次性生成
// （POI 造含 ${占位符} 的段落），脚本/表格/页眉页脚里的占位符都会替换。
// 元数据时间戳固定 → 两次跑出的 docx 逐字节一致。
dataset("开户") {
    rows 2
    field "custNo", type: "seq", prefix: "K2026", width: 5
    field "姓名", type: "name"
    field "金额", type: "decimal", min: "1000.00", max: "99999.99", scale: 2
    field "日期", type: "date", from: "2026-01-01", to: "2026-01-31", format: "yyyy-MM-dd"
    output "通知书", sink: "word",
        template: "模板.docx",
        path: "out/开户_{值:custNo}.docx"
}
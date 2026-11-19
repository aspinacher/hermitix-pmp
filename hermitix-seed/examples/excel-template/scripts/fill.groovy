// Excel 模板填充（docs/31 #18、docs/32 MDU-14）：往带样式的模板里填数据。
// 模板由本目录的 make-template.groovy 自举生成（不依赖外部编辑器），
// 占位符 {{姓名}}/{{金额}} 与下面字段名一一对应。
// 数字字面量自动转数值单元格（Excel 里可参与合计）。
dataset("合同") {
    rows 3
    field "custNo", type: "seq", prefix: "C", width: 4
    field "姓名", type: "name"
    field "金额", type: "decimal", min: "100.00", max: "999.99", scale: 2
    output "明细", sink: "excel-template",
        template: "模板.xlsx",
        path: "合同_{值:custNo}.xlsx"
}
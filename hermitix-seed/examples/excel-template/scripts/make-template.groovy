// 自举第一步：**用 Excel 输出端自己造一份模板**（单元格值是 {{占位符}} 文本）。
// 本目录的「模板.xlsx」就是这么来的——不依赖任何外部编辑器或二进制文件。
//   跑法：hg run scripts/make-template.groovy，然后把批次里的 模板.xlsx 复制到本目录。
dataset("模板") {
    rows 1
    field "模板", type: "const", value: "{{姓名}}"
    field "金额", type: "const", value: "{{金额}}"
    output "Sheet1", sink: "excel", path: "模板.xlsx"
}
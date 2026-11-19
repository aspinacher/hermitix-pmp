// 报文模板引擎（docs/32 MDU-2、docs/04 §5）：内联三段式（header/rows/footer）
// + 四类占位符。custom 逃生舱算「分/元拆分」这类声明式做不到的逻辑。
// 同时按 escape: "xml" 产一份 XML 报文（字段值按 XML 转义）。
dataset("对账") {
    rows 3
    field "serial", type: "seq", prefix: "26261112", width: 7
    // custom：声明式做不到的「按位拆分」——闭包写的分/元
    field "分", type: "int", min: 0, max: 99
    field "元", type: "custom", generate: { f ->
        new java.math.BigDecimal(f.field("分").asText()).multiply(new java.math.BigDecimal(100))
    }
    output "MT940", sink: "template", path: "MT940.txt",
        header: ''':20:{date:yyyyMMdd}
:25:26261112CNY0001234567
''',
        rows: ''':61:2611121234D{值:元:%013d},{值:分:%02d}NTRFNONREF//{值:serial}
''',
        footer: ''':62F:C261112CNY{汇总:sum:元}.{汇总:count}
-}'''
    // 同一份数据的 XML 报文形态（escape 让字段值安全进 XML）
    output "报文", sink: "xml", path: "对账.xml", root: "对账单", record: "交易",
        declaration: false
}
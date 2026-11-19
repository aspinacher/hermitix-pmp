// CSV 输出示例（docs/04 §5）：同时展示三个引擎级横切参数
// —— nullRate（空值注入）/ edgeRate（边界值注入）/ widthMode（全半角）。
dataset("客户") {
    rows 5
    field "custNo", type: "seq", prefix: "C", width: 4
    field "name", type: "name"
    field "amount", type: "decimal", min: "10.00", max: "999.00", scale: 2
    // 边界值注入：10% 的行取 min/max 两端（测下游对极值的处理）
    field "balance", type: "decimal", min: "0.00", max: "999999.99", scale: 2,
        edgeRate: 0.1
    // 全半角：整列转全角（测下游 trim/长度/编码兼容）
    field "summary", type: "const", value: "月度对账", widthMode: "full"
    // 空值注入：20% 的行出空串（测下游是否当 null）
    field "remark", type: "const", value: "测试数据", nullRate: 0.2
    output "明细", sink: "csv", path: "客户.csv"
}
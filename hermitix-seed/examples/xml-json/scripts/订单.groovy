// XML/JSON 输出（docs/04 §5、docs/32 MDU-3/4）：**同一实体多输出端**——
// 引擎只生成一趟，同时写 XML（数组结构）与 JSON（ndjson，逐行一个对象）。
// lineSep 默认 LF（保证同数据两次跑出的字节一致，复现才不会误判）。
dataset("订单") {
    rows 3
    field "orderNo", type: "seq", prefix: "O", width: 4
    field "amount", type: "decimal", min: "10.00", max: "99.99", scale: 2
    field "tradeDate", type: "date", from: "2026-01-01", to: "2026-01-31",
        format: "yyyy-MM-dd"
    // XML：root/record 定标签名，declaration 控制是否写 <?xml …?>
    output "报文", sink: "xml", path: "订单.xml",
        root: "订单列表", record: "订单", declaration: false
    // JSON：format: "ndjson" 逐行一个对象（默认 array 为整个数组）
    output "流水", sink: "json", path: "订单.ndjson", format: "ndjson"
}
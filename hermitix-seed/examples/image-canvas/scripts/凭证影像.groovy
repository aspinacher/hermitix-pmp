// 影像合成（docs/31 #24、docs/32 MDU-14）：底图 + 字段文字 + 图章位 + 确定性噪声，
// 每行一张「凭证影像」——给影像平台/验章环节造数据。
//
// 看点：噪声按「行号 + 种子」派生（**不是**全局随机流），
// 所以同 seed 两次产出的 PNG 逐字节一致——replay 不会因噪点漂移而误判（坑 14 的成果）。
// fields 只列要叠加的字段（不列 = 全部）；noise: 0.05 是强度。
dataset("凭证") {
    rows 3
    field "voucherNo", type: "seq", prefix: "V", width: 5
    field "amount", type: "decimal", min: "100.00", max: "999.99", scale: 2
    field "tradeDate", type: "date", from: "2026-01-01", to: "2026-01-31",
        format: "yyyy-MM-dd"
    output "影像", sink: "image-canvas", path: "imgs/{值:voucherNo}.png",
        fields: ["voucherNo", "amount", "tradeDate"],
        seal: true, sealText: "SEAL",
        noise: 0.05, width: 640, height: 400, format: "png"
}
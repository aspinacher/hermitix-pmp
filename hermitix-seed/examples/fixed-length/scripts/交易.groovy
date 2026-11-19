// 多段布局定长（docs/12 §5.1、docs/32 MDU-1）：头(H)/尾(T)与正文**各按各的行宽**。
// 对比：不开 ownWidth 时头尾会被补齐到正文行宽（向后兼容，docs/22 §12）。
dataset("交易") {
    rows 3
    field "serial", type: "seq", prefix: "", width: 4
    field "amount", type: "decimal", min: "1.00", max: "99.99", scale: 2
    output "文件", sink: "fixed-file", path: "{entity}.txt", lineSep: "LF",
        columns: [
            [field: "serial", at: 0, len: 4],
            [field: "amount", at: 4, len: 8, align: "right", pad: "0"]
        ],
        header: [code: "H", ownWidth: true,
                 columns: [[value: "const:20261113", at: 1, len: 8]]],
        trailer: [code: "T", ownWidth: true,
                  columns: [[value: "count", at: 1, len: 7,
                             align: "right", pad: "0"]]]
}
// 每行一图（docs/19 §4）：path 里的 {值:字段} 就是子目录+文件名模板，
// 产物按行落成 qrcode/C0001.png、C0002.png……（docs/31 #22 的常见形态）。
// 图内容取 qr 指定的字段；watermark 可选叠加浅色水印。
dataset("客户") {
    rows 4
    field "custNo", type: "seq", prefix: "C", width: 4
    output "二维码", sink: "image", path: "qrcode/{值:custNo}.png",
        qr: "custNo", width: 120, height: 120
}
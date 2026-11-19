// 一维条码（docs/31 #23、docs/32 MDU-6）：bar 指定内容字段，
// 默认 CODE_128（字母数字均可）；也支持 CODE_39/EAN_13/EAN_8/ITF/UPC_A。
// 注意 EAN_13 只吃纯数字且定长 13——内容不合法会直接报错（不静默出坏码）。
// 产物可用手机扫码枪/ZXing 反解（BarcodeSinkTest 就是这么验的）。
dataset("凭证") {
    rows 3
    field "凭证号", type: "seq", prefix: "V2026", width: 5
    output "条码", sink: "barcode", path: "barcode/{值:凭证号}.png",
        bar: "凭证号", width: 320, height: 120
}
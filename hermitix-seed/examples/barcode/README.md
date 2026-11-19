# 一维条码

```bash
cd ../../ && hx run examples/barcode/scripts/条码.groovy -w examples/barcode
```

看点：`bar:` 指定内容字段，默认 CODE_128（字母数字都行）。
也支持 CODE_39 / EAN_13 / EAN_8 / ITF / UPC_A——EAN_13 只吃纯数字且定长 13，
内容不合法会直接报错（不静默出坏码）；QR 等 2D 格式会指路 `sink: "image"` 的 `qr:`。
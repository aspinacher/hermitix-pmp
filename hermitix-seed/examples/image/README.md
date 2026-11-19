# 每行一图（二维码图）

```bash
cd ../../ && hx run examples/image/scripts/二维码.groovy -w examples/image
```

看点：`path: "qrcode/{值:custNo}.png"` 让产物落**子目录**（docs/12 §6：`{值}` 即目录模板），
每行一张二维码图——下游按单号目录一扫即得。

`qr:` 指定编码进二维码的字段；`width/height` 定尺寸。
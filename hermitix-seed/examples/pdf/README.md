# 电子回单 PDF（每行一单）

```bash
cd ../../ && hx run examples/pdf/scripts/回单.groovy -w examples/pdf
```

看点：`path: "receipts/{值:receiptNo}.pdf"` 每行一份——抬头/单号/明细表/防伪二维码/图章位/脚注。
二维码内容取 `qr:` 指定的字段，渲染位图可反解（测试就是这么验的）。
文档 `/ID` 由文件名+抬头派生 → 同数据两次跑出的 PDF **逐字节一致**（PDFBox 随机 ID 那个坑的修法，见 docs/28 §37）。

⚠️ 默认字体只支持 ASCII：中文抬头/脚注需 `font: 思源黑体.ttf`（单个 .ttf，不支持 .ttc）。
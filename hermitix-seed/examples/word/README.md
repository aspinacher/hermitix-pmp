# Word 模板填充

```bash
cd ../../ && hx run examples/word/scripts/通知书.groovy -w examples/word
```

看点：行方 `.docx` 模板里写 `${字段}` 占位符（段落/表格/页眉页脚都能替换），
逐行填出每行一份通知书——「按模板交数」的 Word 形态。

模板 `scripts/模板.docx` 由 `tools/gen/MakeWordTemplate.java` 一次性生成
（POI 造含占位符的文档）；要改模板直接编辑它，或用同款 POI 代码重新生成。
元数据时间戳固定 → 同数据两次跑出的 docx 逐字节一致。
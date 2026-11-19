# Excel 流式导出

```bash
cd ../../ && hx run examples/excel/scripts/客户.groovy -w examples/excel
```

看点：日期字段进**真正的日期单元格**（yyyy-mm-dd 格式）、小数进数值列；
元数据时间戳固定为 epoch，同数据两次跑出的 `.xlsx` 逐字节一致（replay 不误判）。

`path` 里写 `{值:字段}` 即可「每行一个文件」（见 `excel-template/` 的用法）。
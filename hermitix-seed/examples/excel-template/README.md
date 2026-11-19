# Excel 模板填充（自举两段式）

```bash
cd ../../ && hx run examples/excel-template/scripts/make-template.groovy -w examples/excel-template   # 一次性：重新生成模板
cd ../../ && hx run examples/excel-template/scripts/fill.groovy -w examples/excel-template
```

看点：

- **模板自己造**：`make-template.groovy` 用 Excel 输出端产一份单元格值为 `{{姓名}}`/`{{金额}}` 的 `模板.xlsx`（已随示例提交到 `scripts/` 旁），不依赖外部编辑器
- `fill.groovy` 按 `template:` 指向的模板逐行填充，**保留单元格样式**；数字字面量自动转数值单元格（可参与合计）
- `path: "合同_{值:custNo}.xlsx"` 每行一份
- 模板路径相对**脚本所在目录**（`SinkContext.base()`），与字典同源（CLAUDE.md 坑 10 的基准约定）
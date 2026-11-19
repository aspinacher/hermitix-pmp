# 报文模板引擎

```bash
cd ../../ && hx run examples/template/scripts/对账报文.groovy -w examples/template
```

看点：

- 内联三段式 `header`/`rows`/`footer`（三引号 `'''` 保留字面换行）
- 四类占位符：`{date:yyyyMMdd}`（运行期时刻，控制节点预渲染）、`{值:字段:%013d}`（行级+格式化）、`{汇总:sum:字段}`（汇总勾稽）、`{param:名}`（来自 `--param 名=值`）
- **custom 逃生舱**算声明式做不到的逻辑（本示例：分→元的金额拆分）
- 同一实体同时产 MT940 文本与 XML 两份报文

`{汇总:sum:元}.{汇总:count}` 落款就是 docs/12 §5 的头尾汇总思想在报文端的落地。
# CSV 输出 + 三个横切参数

```bash
cd ../../ && hx run examples/csv/scripts/客户.groovy -w examples/csv
```

看点：

- `nullRate: 0.2` → 该列 20% 的行出空串（下游能否当 null 处理）
- `edgeRate: 0.1` → 10% 的行取 `min`/`max` 两端（极值兼容）
- `widthMode: "full"` → 整列 ASCII 全角化（下游 trim/长度/编码炸弹）

三个参数都是**字段级、引擎级**（原 `docs/01` §4.1，已归档；现见根树造数域册 DSL 契约节），同种子重跑注入位置一致。
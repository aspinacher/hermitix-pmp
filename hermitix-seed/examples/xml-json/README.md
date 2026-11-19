# XML / JSON 输出（同一实体多输出端）

```bash
cd ../../ && hx run examples/xml-json/scripts/订单.groovy -w examples/xml-json
```

看点：一个 `dataset` 两个 `output`——引擎只生成一趟，同时写 `订单.xml`（数组结构）与 `订单.ndjson`（逐行一个对象）。
`declaration: false` 控制是否写 `<?xml …?>`；`format: "ndjson"` 是流式逐行形态。
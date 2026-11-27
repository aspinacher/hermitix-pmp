# hermitix-seed 示例工作区

> 每个子目录是一个**可直接跑**的工作区：`cd <子目录> && hx run scripts/<脚本>`。
> 示例同时是文档——脚本里的参数写法等价于根树造数域册 DSL 契约节（原 docs/01 已归档）。
> `tools/specs/` 之外的完整跑法见各目录 README。

## 索引

| 目录 | 展示能力 | 外部依赖 |
|---|---|---|
| `csv/` | CSV 输出、字典/占比、`widthMode` 全半角 | 无 |
| `fixed-length/` | 定长多段布局（`ownWidth` 真双定长）、汇总块 | 无 |
| `xml-json/` | XML/JSON sink（数组 + ndjson）、`lineSep` | 无 |
| `template/` | 报文模板引擎：内联 header/rows/footer + 文件模板 + `{值}/{汇总}` 占位符 | 无 |
| `excel/` | Excel 流式导出（类型化单元格）、`{值:字段}` 每行一文件 | 无 |
| `excel-template/` | Excel 模板填充（自举：本目录先用 excel 产模板再填） | 无 |
| `pdf/` | 回单版式 PDF（二维码/图章位/脚注） | 无 |
| `statement-pdf/` | 多行分组对账单（一客户多笔一份） | 无 |
| `image/` | 每行一图（二维码图） | 无 |
| `image-canvas/` | 影像合成（底图+文字+图章+确定性噪声） | 无 |
| `barcode/` | 一维条码 CODE_128/EAN_13 | 无 |
| `word/` | Word `.docx` 模板填充 | 无 |
| `jdbc/` | H2 落库（内存库，跑完可查 SQL） | 无（H2 内嵌） |
| `post-processing/` | `post:` 链：checksum → zip → aes-encrypt | 无（加密口令走 env） |
| `sftp/` | `post:` 链收尾：SFTP 投递 | **需远端 SFTP + JSch jar** |
| `kafka/` | Kafka sink（反射装载客户端） | **需 Kafka broker** |
| `redis/` | Redis sink（原生 RESP） | **需 Redis 实例** |

## 维护约定

- 新增 sink/参数时**同批补一个示例**（示例腐烂比没有示例更糟）
- `ExamplesTest` 会真的跑一遍每个无外部依赖的示例并 verify——示例坏了测试红
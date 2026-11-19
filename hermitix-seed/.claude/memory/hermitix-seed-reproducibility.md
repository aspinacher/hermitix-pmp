# hermitix-seed 项目记忆 · 产物可复现口径（逐端口账单）

> 「值可复现 ≠ 产物可复现」。每加一个落盘端，按本清单过一遍。
> 2026-11-11~13 逐个端实测 + 2026-11-12~13 修掉的三例记在最后。

## 确定性来源（已固化的口径）

| 端/层 | 随机源 | 修法 |
|---|---|---|
| PDF（回单/对账单） | PDFBox 每次 save 生成随机 `/ID` | 由「目标文件名 + 标题/列」SHA-256 派生 |
| xlsx（POI 流式） | `docProps/core.xml` 写墙钟 | created/modified/lastModifiedBy 固定（EPOCH + "hermitix-seed"） |
| xlsx（POI 模板填充） | `XSSFWorkbook.write()` 的 **zip 条目**墙钟（元数据固定治不了这一层） | POI 先写 ByteArrayOutputStream → 再用 JDK Zip 重写：**固定 DOS 时间戳 1980-01-01T00:00:02 + 按名排序**（与 ZipPostProcessor 同口径） |
| png（影像合成） | 噪点用全局随机流 | 噪点由「文件名 hash + 行号」派生的 `Random`（同 seed PNG 逐字节一致） |
| zip（后处理） | 条目时间 + 顺序 | 固定时间戳 + 按名排序 + BEST_SPEED |
| AES-GCM（后处理） | 盐/IV | 由「口令 + 文件名」SHA-256 派生（**不是 SecureRandom**——否则同口令同明文不可复现） |
| 引擎修饰层 | nullRate/edgeRate 掷骰 | `purpose="null"/"edge"` 独立种子流 → 同种子注入位置一致、分片等价 |

## post 链的「存活登记」语义（2026-11-13 重写）

`PostProcessor.process(batchDir, inputs, options)` 返回**本步产物**；输入可能被删
（aes 删明文、zip cleanup、sftp cleanup）。RunService.postProcess 的口径：

1. 无 post → `produced.addAll(own)`（原产物照常登记）
2. 有 post → 链上每步 `current.addAll(own)` 后 `removeIf(!Files.exists)`，
   **链尾统一登记**：own 里的原产物只补 `produced`（manifest 已由
   collectArtifacts 记过——再记就是双记），新产物两头都记
3. `manifest.retainExisting()`：剔除删除前入清单的条目（否则 verify 逐条报
   「文件缺失」、write 阶段 shaOf 直接抛）

## 其他本会话确认的可复现边界

- 文本 sink 显式 `lineSep` 默认 LF（Windows `newLine()` 会引入 CRLF 差异）
- SFTP/Redis/Kafka 等**外部系统**不进复现对账（产物在远方，manifest.files
  可为空——JDBC 同理，库里就是产物）
- ExcelTemplateSink 的「模板自举」：占位符写成 `{{字段}}` 的单元格值即可当模板
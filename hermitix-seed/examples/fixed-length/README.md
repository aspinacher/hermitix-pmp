# 多段布局定长（ownWidth 真双定长）

```bash
cd ../../ && hx run examples/fixed-length/scripts/交易.groovy -w examples/fixed-length
```

看点：头(H)/尾(T)与正文**各按各的行宽**——不再被补齐到正文宽。
把脚本里两处 `ownWidth: true` 删掉再跑，就是**向后兼容**的旧行为（头尾补齐到正文宽）。

产物 `交易.txt` 三行宽各不相同，`verify`/`replay` 均逐字节稳定（LF 行尾）。
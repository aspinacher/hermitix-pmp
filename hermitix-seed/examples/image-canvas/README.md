# 影像合成（凭证影像）

```bash
cd ../../ && hx run examples/image-canvas/scripts/凭证影像.groovy -w examples/image-canvas
```

看点：底图 + 字段文字 + 图章位 + **确定性噪声**（模拟扫描噪点）。
噪声按「行号+种子」派生而非全局随机流——同 seed 两次产出的 PNG 逐字节一致，
`replay` 不会因噪点漂移误判（docs/28「值可复现 ≠ 产物可复现」在影像端的落地）。

`background:` 可指定工作区内底图（缺省白底）；`fields:` 限定叠加哪些字段。
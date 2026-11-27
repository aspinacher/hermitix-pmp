# hermitix-seed 使用速查

一句话：写个 Groovy 脚本描述造数逻辑，`run` 出测试数据（CSV / 定长 / Excel / 入库 / 图片 / PDF），
同种子重跑逐字节一致。详细设计见根树 [../docs/README.md](../docs/README.md)（seed 对应件：
03 册 M12 造数域册；原位 `docs/` 已归档只读，禁引为规格）。

## 1. 构建一次（需 JDK 25，工具自动处理）

```bash
tools/bin/hx-probe.exe              # 确认这台机器能编译
tools/bin/hx-mvn.exe -o package     # 打 jar
```

> 下文 `hx` 指 `tools/bin/hx-run.exe`；改过代码后加 `--classpath` 直跑最新 class，
> 平时可不加（走 jar）。

## 2. 日常五步

```bash
hx cli check   脚本.groovy -w .            # ① 校验脚本（有错会退出码 1）
hx cli preview 脚本.groovy -n 5 -w .       # ② 预览前 5 行，不落盘
hx cli run     脚本.groovy -w .            # ③ 造数 → output/<日期>_<时间>_<批次>/
hx cli verify  output/<批次目录>            # ④ 核验校验和
hx cli replay  output/<批次目录> -w .       # ⑤ 复现（应报「复现一致」）
```

## 3. 最小脚本（照抄可跑）

```groovy
// 客户造数.groovy
dataset("客户") {
    rows 5
    field "custNo", type: "seq", prefix: "C", width: 4
    output "客户表", sink: "csv", path: "{entity}.csv"
}
```

- 字段类型 17 种：`seq / const / enum / int / decimal / date / str / dict / ref /
  idcard / phone / email / bankcard / name / address / uscc / custom`（逃生舱，
  参数见根树造数域册 DSL 契约节（原 docs/01 §4 与 §4.1 横切参数 nullRate/edgeRate/widthMode 已归档））。
- 输出端 15 种：把 `sink: "csv"` 换成 `fixed-file`（定长，多段 ownWidth）/ `xml` /
  `json` / `excel` / `excel-template`（模板填充）/ `jdbc` / `image`（二维码）/
  `image-canvas`（影像合成）/ `barcode`（条码）/ `pdf` / `statement-pdf`（回单）/
  `statement-group-pdf`（分组对账单）/ `word`（模板）/ `kafka` / `redis`（消息）。
  每种都有可跑示例：`cd examples/<目录> && hx run scripts/<脚本>`（清单见 examples/README.md）。
- 跨实体关联靠行号：`field "custId", type: "ref", from: "客户", field: "custNo", by: "mod(1000)"`。

## 4. 其余命令

15 条：`run preview check infer diff verify replay plugin serve pack unpack param exec-node node gui`。
常用的另几条：

```bash
hx cli infer 样例.txt -o 草稿.groovy      # 从样例反推脚本初稿
hx cli diff  样例.txt 脚本.groovy -w .    # 预演 vs 样例形态比对（定长按字节、分隔 CSV/TSV 按列，自动判别）
hx cli param set 脚本.groovy 客户 年龄 max 200   # 改字段参数
hx cli serve -w . -p 8080                # 起 Web 端（长驻）
```

每条命令的具体参数用 `--help` 看，如 `hx cli run --help`。

## 5. 出问题先看这三条

1. **工作区根下的 `hermitix-seed.yaml`**：`encoding` 决定输出与字典/脚本/配置的解码（GBK
   存量场景就写 `encoding: GBK`）；`outputRoot` 决定产出到哪。
2. **改了代码没生效**：先跑 `tools/bin/hx-stamp.exe`，或给 `hx` 加 `--classpath`。
3. **`run` 返回 0 不代表产物对**：验收以 ④⑤（verify + replay）为准。

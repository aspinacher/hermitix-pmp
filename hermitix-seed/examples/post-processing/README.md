# 输出后处理链（checksum → zip → aes-encrypt）

```bash
cd ../../ && HERMITIX_EXAMPLE_PWD=交付口令 hx run examples/post-processing/scripts/交付包.groovy -w examples/post-processing
```

看点（声明顺序即执行顺序，前一步的产物进后一步）：

1. `checksum` → 每个产物旁写 `<文件>.sha256`（`sha256sum -c` 兼容）
2. `zip`（`name:` 定包名）→ `交付.zip`：**固定时间戳 + 排序 + 固定压缩级别**（同数据两次跑出的 zip 逐字节一致）
3. `aes-encrypt`（`passwordEnv:`）→ `.enc`：AES-256-GCM + PBKDF2 60 万次，盐/IV **确定性派生**（同口令同明文逐字节可复现）

口令只走环境变量（或 `-D` 同名兜底），**不进脚本、不进清单**；默认删除明文
（`keepPlain: true` 可保留）。清单只登记**存活**文件——被删的明文不会留在清单里
（否则 verify 逐条报「文件缺失」）。
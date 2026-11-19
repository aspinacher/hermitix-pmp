// 输出后处理链（docs/04 §0.1、docs/32 MDU-5/12）：一个 output 的产物写完后，
// 按 post: 声明**顺序**过三个内置后处理器——校验文件 → 打包 → 加密。
//   ① checksum  每个产物旁写 <文件>.sha256（sha256sum -c 兼容格式）
//   ② zip       打包成 交付.zip（**固定时间戳 + 排序 + 固定压缩级别** → 逐字节可复现）
//   ③ aes-encrypt 加密成 .enc（AES-256-GCM、PBKDF2 60 万次、盐/IV 确定性派生）
// 口令只走环境变量（或 -D 同名兜底），**不进脚本、不进清单**；明文默认删除。
dataset("客户") {
    rows 2
    field "custNo", type: "seq", prefix: "C", width: 4
    field "name", type: "name"
    output "明细", sink: "csv", path: "客户.csv",
        post: [
            [type: "checksum"],
            [type: "zip", name: "交付.zip"],
            [type: "aes-encrypt", passwordEnv: "HERMITIX_EXAMPLE_PWD"]
        ]
}
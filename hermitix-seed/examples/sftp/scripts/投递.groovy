// SFTP 投递（docs/31 #29、docs/32 MDU-12）：产物写完后按 post: 声明上传到远端目录。
// 口令只走环境变量（或 -D 同名兜底），**不进脚本、不进清单**。
// cleanup: true 时上传成功即删本地（与 aes-encrypt 删明文同一口径）；
// false（默认）时本地产物仍是产物，清单登记它们。
//
// ⚠️ 运行前提：classpath 上要有 JSch（com.jcraft:jsch）——重依赖不进 shaded jar，
// 缺库时报中文指路；远端目录必须已存在（cd 失败会说清是目录不可达还是不可写）。
dataset("客户") {
    rows 3
    field "custNo", type: "seq", prefix: "C", width: 4
    field "name", type: "name"
    output "明细", sink: "csv", path: "客户.csv",
        post: [
            [type: "sftp",
             host: "127.0.0.1",
             user: "tester",
             remoteDir: "/upload/hermitix-seed",
             passwordEnv: "HERMITIX_SFTP_PWD"]
        ]
}
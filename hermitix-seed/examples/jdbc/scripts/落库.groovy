// JDBC 落库（docs/16、docs/04 §5）：统一规范 §1#6 持久化一律 **MySQL 8**——
// 本示例对 docker mysql:8.4 落库（容器启动命令见同目录 README，2026-11-18 P2 自 h2 文件库迁移）。
// createTable: true 时按脚本声明自动建表（列类型由字段逻辑类型推导）。
dataset("客户") {
    rows 3
    field "custNo", type: "seq", prefix: "C", width: 4
    field "name", type: "name"
    field "amount", type: "decimal", min: "100.00", max: "999.99", scale: 2
    field "openDate", type: "date", from: "2026-01-01", to: "2026-01-31",
        format: "yyyy-MM-dd"
    output "db", sink: "jdbc",
        url: "jdbc:mysql://127.0.0.1:13317/hermitix_seed_demo",
        user: "root", password: "hermitix_p2",
        driver: "com.mysql.cj.jdbc.Driver",
        table: "customer",
        createTable: true,
        batchSize: 100
}

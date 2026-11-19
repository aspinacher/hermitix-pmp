// Redis 输出（docs/31 #26、docs/32 MDU-13）：原生 RESP 实现、零第三方依赖。
// mode: "hash"（默认，每行一个 hash <前缀>:<行号>）或 "list"（每行一条 JSON）。
// 本示例**需要本地 Redis**（localhost:6379）。
dataset("账户") {
    rows 3
    field "custNo", type: "seq", prefix: "C", width: 4
    field "name", type: "name"
    field "balance", type: "decimal", min: "100.00", max: "999.99", scale: 2
    output "缓存", sink: "redis",
        host: "localhost", port: 6379,
        mode: "list"
        // hash 模式：<keyPrefix>:<行号> — HSET 字段名=值
        // keyPrefix 缺省取目标文件名去扩展名；ttl 指定过期秒数
}
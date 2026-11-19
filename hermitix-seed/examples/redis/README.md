# Redis 输出

```bash
cd ../../ && hx run examples/redis/scripts/账户缓存.groovy -w examples/redis
```

**需要本地 Redis**（`localhost:6379`）。与 Kafka 形成对照：这个 sink 是
**原生 RESP、零第三方依赖**——不需要任何 jar 就能跑。

`mode: "list"` 每行一条 JSON（`LPUSH <前缀> …`）；`mode: "hash"`（默认）每行一个
`<keyPrefix>:<行号>` hash（HSET 字段名=值）；`keyPrefix` 缺省取目标文件名去扩展名；
`ttl` 可指定过期秒数。
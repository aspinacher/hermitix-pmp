# JDBC 落库（MySQL 8）

```bash
# ① 起演示用 MySQL 8.4（端口/口令与脚本一致；重复演示先 docker rm -f hermitix-seed-p2-mysql）
docker run -d --name hermitix-seed-p2-mysql -p 13317:3306 ^
  -e MYSQL_ROOT_PASSWORD=hermitix_p2 -e MYSQL_DATABASE=hermitix_seed_demo mysql:8.4
# ② 等容器健康后，从仓库根跑（驱动已在 test/runtime classpath，无需另装）
tools\bin\hx-run --classpath cli run examples/jdbc/scripts/落库.groovy -w examples/jdbc
# ③ 核对落库
docker exec hermitix-seed-p2-mysql mysql -uroot -phermitix_p2 hermitix_seed_demo -e "SELECT * FROM customer"
```

看点：`createTable: true` 时按脚本声明**自动建表**（列类型由字段逻辑类型推导，
MySQL 方言见 docs/16）；`batchSize` 控制批量提交。重复跑会往同一张表**累积追加**
（默认种子值也逐次相同），要干净数据先 `TRUNCATE customer` 或重建容器。

**历史口径（2026-11-18 P2 迁移）**：本示例原为 h2 文件库（`jdbc:h2:./db/customer`，
落仓库根 `db/customer.mv.db`）。统一规范 §1#6 定版「MySQL 8 + MyBatis，h2 仅 test scope」
后，示例改指 docker mysql:8.4；仓库根那份 219 行旧 schema 的 h2 文件已删除。
h2 在本项目只剩 test scope 的内存库用法（如 StoreMyBatisTest 的 MODE=MySQL）。

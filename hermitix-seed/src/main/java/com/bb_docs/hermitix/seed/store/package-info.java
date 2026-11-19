/**
 * 存储层（统一技术风格规范 §1.6/§5）：MySQL8 + MyBatis（XML mapper）+ HikariCP + Flyway，
 * 无 Spring。当前为「双轨」形态：
 * <ul>
 *   <li>生产路径：schema {@code hermitix_seed}（MySQL8，驱动 runtime 作用域进 fat jar）；</li>
 *   <li>测试/示例路径：h2（test scope，MODE=MySQL 跑同一套迁移与 mapper）。</li>
 * </ul>
 * 2026-11-18 P2 处置：examples/jdbc 演示已改指 docker mysql:8.4（examples/jdbc/README.md），
 * 仓库根旧 h2 文件 db/customer.mv.db（219 行旧 schema）已删除；h2 只剩 test scope 内存库用法。
 * MySQL 真库集成测试按规范 §11 留 P2（Testcontainers 方案标注）。
 */
package com.bb_docs.hermitix.seed.store;

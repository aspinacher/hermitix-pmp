package com.bb_docs.hermitix.seed.store;

import java.math.BigDecimal;
import java.time.LocalDate;

/** {@code hermitix_seed.customer} 行对象（JDBC 示例与 store 双轨共用表结构）。 */
public record Customer(Long id, String custNo, String name, BigDecimal amount, LocalDate openDate) {
}

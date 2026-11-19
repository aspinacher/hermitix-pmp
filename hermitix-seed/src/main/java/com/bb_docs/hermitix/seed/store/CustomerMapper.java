package com.bb_docs.hermitix.seed.store;

import java.util.List;

import org.apache.ibatis.annotations.Param;

/** customer 表映射；SQL 一律在 XML（同包 CustomerMapper.xml，规范 §5）。 */
public interface CustomerMapper {

    /**
     * 插入一行；自增 id 回填进参数载体（XML useGeneratedKeys/keyProperty，P1 遗留观察项）。
     * 参数不用 {@link Customer}：record 无 setter，Jdbc3KeyGenerator 写不进去（2026-11-18 探针实测）。
     */
    int insert(CustomerInsert row);

    Customer byCustNo(@Param("custNo") String custNo);

    List<Customer> all();

    long count();
}

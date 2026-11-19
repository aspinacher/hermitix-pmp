package com.bb_docs.hermitix.seed.store;

import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * {@code customer} 表的 insert 参数载体（可变）。
 *
 * <p>为什么不让 {@link Customer}（record）直接当 insert 参数：自增回填要由
 * Jdbc3KeyGenerator 往参数对象**写** {@code keyProperty} 指向的属性，而 record 组件
 * 没有 setter——2026-11-18 探针实测，{@code MetaObject.setValue("id", ...)} 对
 * record 抛 {@code ReflectionException: There is no setter for property named 'id'}。
 * 故 P1 遗留观察项「insert 补 keyProperty 自增回填」配一个可变载体：
 * XML {@code useGeneratedKeys="true" keyProperty="id"}，insert 执行后 id 回填进来，
 * record 本身保持不可变值对象（统一规范 §3）。
 */
public final class CustomerInsert {

    private String custNo;
    private String name;
    private BigDecimal amount;
    private LocalDate openDate;

    /** insert 执行后由 MyBatis 回填的自增主键（XML keyProperty="id"）。 */
    private Long id;

    public CustomerInsert(String custNo, String name, BigDecimal amount, LocalDate openDate) {
        this.custNo = custNo;
        this.name = name;
        this.amount = amount;
        this.openDate = openDate;
    }

    public String custNo() {
        return custNo;
    }

    public void setCustNo(String custNo) {
        this.custNo = custNo;
    }

    public String name() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public BigDecimal amount() {
        return amount;
    }

    public void setAmount(BigDecimal amount) {
        this.amount = amount;
    }

    public LocalDate openDate() {
        return openDate;
    }

    public void setOpenDate(LocalDate openDate) {
        this.openDate = openDate;
    }

    public Long id() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }
}

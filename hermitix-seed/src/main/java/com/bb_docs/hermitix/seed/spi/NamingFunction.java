package com.bb_docs.hermitix.seed.spi;

import com.bb_docs.hermitix.seed.spi.model.NamingContext;

import com.bb_docs.hermitix.seed.spi.model.NamingContext;

/** 命名占位符函数插件：为命名模板提供自定义占位符 {@code {名:参数}}（见 docs/05 §7）。 */
public interface NamingFunction {

    /** 占位符名，如 {@code "myOrgCode"}。 */
    String name();

    /** 计算替换值；{@code arg} 为 {@code {...:arg}} 中的 arg，可能为 {@code null}。 */
    String apply(NamingContext ctx, String arg);
}

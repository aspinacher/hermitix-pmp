package com.bb_docs.hermitix.seed.kernel;

/**
 * 命名模板渲染（见 docs/05 §2、docs/24 §9）：把 {@code {占位符}} 替换为实际值。
 *
 * <p>支持的占位符：{@code {entity}} {@code {script}} {@code {runId}} {@code {batch}}
 * {@code {date}} {@code {date:格式}} {@code {time:格式}} {@code {datetime:格式}}
 * {@code {seq}} {@code {seq:宽度}} {@code {param:名}}。
 *
 * <p>**解析逻辑已下沉到 {@link PlaceholderTemplate}**（docs/32 MDU-2）：
 * 命名模板是它的恒等转义特例。判据只有一份，才不会出现「同一写法在文件名里
 * 一个语义、在报文模板里另一个语义」的漂移。
 */
public final class NamingTemplate {

    private NamingTemplate() {
    }

    public static String render(String pattern, NamingVars vars) {
        return PlaceholderTemplate.renderRow(pattern, vars, s -> s);
    }
}

package com.bb_docs.hermitix.load.api;

import java.util.Map;

/**
 * 每个虚拟用户的上下文。与 Go 版 {@code api.Context} 对齐。
 *
 * 隔离是这里的关键：虚拟用户之间不得共享 param 游标或关联缓存，
 * 否则同一份参数化数据会被多个用户取到同一条（Go 版
 * {@code internal/agent/tdm_e2e_test.go} 有专门用例）。
 */
public interface Context {

    /** 虚拟用户编号，从 1 开始。 */
    int id();

    /** 当前是第几轮迭代，从 1 开始。 */
    int iteration();

    /**
     * 取一个参数值。
     *
     * @param name 参数名。本地数据文件直接用名字（如 {@code orderId}）；
     *              TDM 通道要带前缀（{@code tdm.orderId}）——
     *              <b>通道由名字前缀决定</b>，这是 docs/19 记的约定。
     *              脚本读的名字必须与场景 params 里声明的那个一字不差，
     *              否则会静默取不到数。
     */
    String param(String name);

    /** 预取一批参数到本地队列。存在理由见 docs/19 §1.3。 */
    void prefetch(String name, int count);

    /** 往关联缓存写一个值（脚本私有，不跨用户）。 */
    void set(String key, Object value);

    /** 从关联缓存读一个值。 */
    Object get(String key);

    /** 关联缓存的全部键（调试用）。 */
    Map<String, Object> all();
}

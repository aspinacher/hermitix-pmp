package com.bb_docs.hermitix.mock.server.contract;

/**
 * 组级会话存储（脚本可见）：同一交易组内、多个请求之间共享的键值空间。
 *
 * <p>典型用法：登录态、OTP 流程、先签约后支付等多步联调场景
 * （《12-模拟完备性与多领域扩展方案》M04，补「交易无状态、跨请求无会话」的缺口）。
 *
 * <p>生命周期与**交易组**绑定：组热加载（重建）/ 卸载（zip 删除）即整体清空——
 * 组隔离语义，不跨组泄漏。脚本经 {@code request.session} 访问（引擎执行前注入）。
 */
public interface SessionStore {

    /**
     * 写入并刷新该键的过期时间（滑动过期：每次写入都重置倒计时）。
     *
     * @return false = 组容量已满被拒写（同键更新不受限）；进程日志会一次性告警
     */
    boolean put(String key, Object value);

    /** 读取；不存在或已过期视为不存在（过期键惰性删除）。 */
    Object get(String key);

    /** 读取；不存在或已过期时返回 {@code defaultValue}。 */
    Object get(String key, Object defaultValue);

    /** 是否存在（且未过期）。 */
    boolean has(String key);

    /** 删除。 */
    void remove(String key);
}

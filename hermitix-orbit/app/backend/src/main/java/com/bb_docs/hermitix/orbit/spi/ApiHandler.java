package com.bb_docs.hermitix.orbit.spi;

import com.bb_docs.hermitix.orbit.script.ScriptContext;

/**
 * 插件 SPI：**接口 / 钩子的处理函数**。
 *
 * <p>入参是 {@link ScriptContext}（请求、数据、当前用户与返回助手），返回可序列化对象或
 * `ctx.ok(..)` / `ctx.error(..)` 信封——与早先脚本版的 `def handle(ctx)` 完全一致。</p>
 *
 * <p>插件从「运行期编译的 Groovy 脚本」改为「编译好的 Java jar」后，清单里的
 * `api[].handler` 指向一个**实现本接口的类全名**，由 {@code PluginLoader} 加载并实例化。
 * 迁移期清单里 `script`（脚本）与此 `handler`（类）并存，走哪条由清单决定。</p>
 *
 * @author aspinacher
 * @since 2026-10-06
 */
@FunctionalInterface
public interface ApiHandler {

    /** 处理一次调用。 */
    Object handle(ScriptContext ctx);
}

package com.bb_docs.hermitix.orbit.spi;

import com.bb_docs.hermitix.orbit.script.ScriptContext;

/**
 * 插件 SPI：**挂钩子处理函数**（如 `afterRequest` 审计留痕）。
 *
 * <p>与 {@link ApiHandler} 的区别：钩子没有返回值，失败只记警告、不影响请求。
 * 插件迁移期清单里 `hooks`（脚本路径）与 `hookHandlers`（实现本接口的类全名）并存。</p>
 *
 * @author aspinacher
 * @since 2026-10-06
 */
@FunctionalInterface
public interface HookHandler {

    /** 处理一次钩子调用。 */
    void handle(ScriptContext ctx);
}

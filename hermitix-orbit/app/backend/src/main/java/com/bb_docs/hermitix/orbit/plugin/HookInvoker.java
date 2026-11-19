package com.bb_docs.hermitix.orbit.plugin;

import com.bb_docs.hermitix.orbit.data.DataAccess;
import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.web.ServerRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Map;

/**
 * 插件钩子的调用方。
 *
 * <p>内核只定义**时机**与调用约定（`def handle(ctx)`，`ctx.response` 是响应摘要），
 * 具体做什么由插件脚本决定。于是「请求留痕」这类横切能力既能由插件提供，
 * 内核又**不依赖它**——没插件时钩子为空，什么都不发生（对应设计里的 `AuditRecorder` 空实现）。</p>
 *
 * <p><b>绝不抛出</b>：一个坏钩子不能让所有请求跟着失败。出错只记警告。</p>
 *
 * @author aspinacher
 * @since 2026-10-04
 */
public class HookInvoker {

    private static final Logger log = LoggerFactory.getLogger(HookInvoker.class);

    /** 时机：接口请求处理完成后 */
    public static final String AFTER_REQUEST = "afterRequest";
    /** 时机：接口请求分派到处理脚本之前（测试流程规范治理点；内核内置，插件可扩展）。 */
    public static final String BEFORE_REQUEST = "beforeRequest";

    private final PluginRegistry registry;
    private final PluginLoader loader;
    private final DataAccess dataAccess;

    public HookInvoker(PluginRegistry registry, PluginLoader loader, DataAccess dataAccess) {
        this.registry = registry;
        this.loader = loader;
        this.dataAccess = dataAccess;
    }

    /** 是否装了任何钩子（没装就完全不必构造上下文）。 */
    public boolean hasAfterRequestHooks() {
        return !registry.hooks(AFTER_REQUEST).isEmpty();
    }

    /**
     * 调用 afterRequest 钩子。
     *
     * @param request 原请求（钩子据此取路径、方法、来源 IP）
     * @param user 当前用户；匿名请求为 null（登录失败这类恰恰是最需要留痕的）
     * @param summary 响应摘要 `{status, code, success, durationMs}`
     */
    public void afterRequest(ServerRequest request, Map<String, Object> user, Map<String, Object> summary) {
        for (Map<String, Object> hook : registry.hooks(AFTER_REQUEST)) {
            PluginLoader.LoadedPlugin plugin = (PluginLoader.LoadedPlugin) hook.get("plugin");
            try {
                ScriptContext context = new ScriptContext(dataAccess);
                context.request = request;
                context.user = user;
                context.response = summary;
                loader.hookHandlerFor(plugin, hook).handle(context);
            } catch (Exception ex) {
                log.warn("钩子执行失败：{}/{} -> {}", plugin.manifest.id, hook.get("handler"), ex.getMessage());
            }
        }
    }
}

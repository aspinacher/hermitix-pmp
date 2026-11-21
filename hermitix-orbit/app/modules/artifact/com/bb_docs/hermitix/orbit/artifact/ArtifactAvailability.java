package com.bb_docs.hermitix.orbit.artifact;

import com.bb_docs.hermitix.orbit.data.SqlCatalog;
import com.bb_docs.hermitix.orbit.script.ScriptContext;

import java.util.List;
import java.util.Map;

/**
 * **制品库的「点用点检」**（S-233 公共组件插件的用法示范）。
 *
 * <p>消费方（ops / spec-performance / mock …）在**真正用到制品的那条路径**上，
 * 判一下「制品库插件在不在」：不在就回**明确错误 1008**
 * （「制品库插件未启用，请到插件管理里启用」），其余能力照常——
 * <b>不让整个域塌掉</b>。</p>
 *
 * <p><b>为什么用「SQL key 在不在」而不是「插件启用了没」</b>：SQL 目录是插件装载的**结果**——
 * key 在，说明那个插件的目录已装载、表已建；key 不在，说明它没生效。</p>
 *
 * <p><b>为什么这个类住在制品库插件里</b>（S-233，2026-11-08 用户指示
 * 「允许存在公共插件给其他插件导入使用」）：判据是**制品库的事**，该由制品库自己说。
 * 消费方 {@code import} 它即可——jar 态下靠**类加载器按 {@code requires} 串联**
 * （见 {@code PluginRuntime}）让制品库的类对消费方可见。</p>
 *
 * <p><b>为什么不早用清单的 {@code requires: ["artifact"]}</b>：那是**插件级硬门**，
 * 依赖不满足会让**整个消费插件**不生效（ops 的运维中心菜单、perf 在项目看板上的性能段
 * 全都跟着消失）——可那些能力与制品毫无关系，**粒度太粗、误伤太大**（S-209）。
 * 故仍用「点用点检」，只是**判据的实现**搬进了公共组件。</p>
 *
 * @author aspinacher
 * @since 2026-11-08
 */
public final class ArtifactAvailability {

    private ArtifactAvailability() {
    }

    /**
     * 消费方真正要用到的那几条 key（**判据与用键必须一致**）。
     *
     * <p>否则「判据说在、实际那条 key 不在」时会掉进 {@code SqlCatalog.sql} 的 fail fast
     * （500 内部错），而我们要的是**明确错误**（1008）。</p>
     */
    public static final List<String> REQUIRED_KEYS =
            List.of("artifact.list", "artifact.byId", "artifact.insert", "artifact.delete", "artifact.byToken");

    /**
     * 制品库可用则返回 {@code null}；不可用则返回一条可直接回给调用方的错误信封。
     *
     * @param ctx 当前请求上下文
     */
    public static Map<String, Object> unavailable(ScriptContext ctx) {
        for (String key : REQUIRED_KEYS) {
            if (!SqlCatalog.keys().contains(key)) {
                return ctx.error(1008, "制品库插件未启用，无法使用制品功能（请在插件管理里启用「制品库」）");
            }
        }
        return null;
    }
}

package com.bb_docs.hermitix.orbit.plugin;

import com.bb_docs.hermitix.orbit.spi.ApiHandler;
import com.bb_docs.hermitix.orbit.spi.EventHandler;
import com.bb_docs.hermitix.orbit.spi.HookHandler;
import com.bb_docs.hermitix.orbit.spi.ScheduledTaskHandler;
import com.bb_docs.hermitix.orbit.spi.SseHandler;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * **处理器标识的跨语言归一**（2026-10-17，对应「上游资产问题清单」P-1 与
 * {@code docs/09_决策记录/2026-10-17-上游资产问题清单处理评审.md}）。
 *
 * <p>问题：插件清单的 {@code api[].handler} 等字段存在**两种写法**——
 * <ul>
 *   <li>Java 全限定类名（FQCN）：{@code com.bb_docs.hermitix.orbit.testcase.CaseList}（主分支存量清单）；</li>
 *   <li>语言无关短 key：{@code testcase.caseList}、{@code defect.list}（Go / Rust 重构分支的清单）。</li>
 * </ul>
 * 两套写法互不兼容，而清单在跨分支复用时会漂移（详见问题清单 P-1）。
 *
 * <p>做法：**短 key 原样查表 + FQCN 反射兜底**。宿主解析 {@code handler} 时——
 * <ol>
 *   <li>先按清单里的**原值**查插件在 {@code handlerKeys} 段登记的「短 key → 类」表，命中就实例化；</li>
 *   <li>查不到（含所有 FQCN 值）按 Java 全限定类名反射。</li>
 * </ol>
 * 于是「新写短 key、旧写 FQCN」同时成立，不必一次性批量改写 346 条存量路由，
 * 也不会让已分发的 jar 全部作废。
 *
 * <p><b>为什么不做「FQCN → 短 key」的机械转换</b>：Rust 分支 {@code handler_key} 试过
 * （末段首字母小写 + 倒数第二段作插件 id），但实测 Go 分支的 key 是**人写的语义名**——
 * {@code com.bb_docs.hermitix.orbit.ops.OpsNodeHandler} 在 Go 清单里叫 {@code ops.host}、
 * {@code com.bb_docs.hermitix.orbit.defect.DefectList} 叫 {@code defect.list}。
 * 机械归一得到的是 {@code ops.opsNodeHandler} / {@code defect.defectList}，
 * **与真实登记的 key 永不相交**——转换完仍然查不到，只是白绕一圈。故只认「原样命中」。</p>
 */
public final class PluginSupport {

    private PluginSupport() {
    }

    /**
     * 从插件的 {@code handlerKeys} 段取「短 key → 处理器实例」表。
     *
     * <p>{@code handlerKeys} 是清单里的**可选**段：一个对象，键是短 key、值是实现类全名。
     * 插件用它声明「我的这些处理器有语言无关的键」；没声明就是空表（纯 FQCN 清单照样跑）。</p>
     *
     * <pre>
     * "handlerKeys": { "ops.host": "com.bb_docs.hermitix.orbit.ops.OpsNodeHandler" }
     * </pre>
     *
     * @param manifest 插件清单
     * @param plugin   已装载的插件（用于反射实例化）
     * @return 短 key → 实例；无声明时返回空表（**不抛**——兜底路径会接着尝试）
     */
    public static Map<String, Object> handlerKeys(PluginManifest manifest,
                                                  PluginLoader.LoadedPlugin plugin) {
        Map<String, Object> keys = new LinkedHashMap<>();
        if (manifest == null || manifest.handlerKeys == null || manifest.handlerKeys.isEmpty()) {
            return keys;
        }
        for (Map.Entry<String, String> entry : manifest.handlerKeys.entrySet()) {
            String key = entry.getKey();
            String className = entry.getValue();
            if (key == null || key.isEmpty() || className == null || className.isEmpty()) {
                continue;
            }
            try {
                Class<?> clazz = plugin.classLoader.loadClass(className);
                Object instance = clazz.getDeclaredConstructor().newInstance();
                if (isSupported(instance)) {
                    keys.put(key, instance);
                }
            } catch (Exception ignored) {
                // 无法实例化的条目跳过：HookHandler / EventHandler / ScheduledTaskHandler
                // 只在各自的分派点被查（见 PluginLoader），这里只收它能处理的类型
            }
        }
        return keys;
    }

    /** 是否是宿主认识的四类处理器之一。 */
    public static boolean isSupported(Object instance) {
        return instance instanceof ApiHandler || instance instanceof SseHandler
                || instance instanceof HookHandler || instance instanceof EventHandler
                || instance instanceof ScheduledTaskHandler;
    }
}

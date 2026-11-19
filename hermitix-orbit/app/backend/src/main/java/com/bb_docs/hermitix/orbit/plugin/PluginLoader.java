package com.bb_docs.hermitix.orbit.plugin;

import com.bb_docs.hermitix.orbit.spi.ApiHandler;
import com.bb_docs.hermitix.orbit.spi.EventHandler;
import com.bb_docs.hermitix.orbit.spi.HookHandler;
import com.bb_docs.hermitix.orbit.spi.ScheduledTaskHandler;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.ObjectMapper;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.net.URL;
import java.net.URLClassLoader;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * 插件加载与处理器实例化。
 *
 * <p>插件是**编译好的 Java jar**：清单 `api[].handler` / `hookHandlers` 指向**实现
 * {@link ApiHandler} / {@link HookHandler} 的类**，由插件自己的 {@link URLClassLoader}
 * （父 = 应用类加载器）加载——**不重新编译、类型安全**。</p>
 *
 * <p>也支持**目录插件**（开发态把 `app/plugins/<id>` 作源码根编译进来）：其类由应用类加载器加载。</p>
 *
 * @author aspinacher
 * @since 2026-10-04
 */
public class PluginLoader {

    private static final Logger log = LoggerFactory.getLogger(PluginLoader.class);

    /** 一个已装载的插件：清单 + 根目录/包 + 类加载器。 */
    public static class LoadedPlugin {
        public PluginManifest manifest;
        /** 目录插件是其目录；jar 插件是其包文件 */
        public File directory;
        /** jar 插件：加载其类的类加载器；目录插件：应用类加载器 */
        public ClassLoader classLoader = PluginLoader.class.getClassLoader();
        /**
         * 清单 {@code handlerKeys} 段实例化后的「短 key → 处理器」表；**{@code null} = 还没建**。
         *
         * <p>惰建（第一次用时才填，见 {@link PluginSupport#handlerKeys}）：绝大多数插件不声明这段，
         * 装载时实例化等于给每个插件都白做一次反射。**每条路由都从这里查**，故不能只建一次就丢——
         * 建成后就地回填，后续查表直接命中。</p>
         */
        public Map<String, Object> handlerKeys;
    }

    private final ObjectMapper json;

    public PluginLoader(ObjectMapper json) {
        this.json = json;
    }

    /** 读取**目录**插件的 `plugin.json`；不存在返回 null。 */
    public PluginManifest readManifest(File directory) {
        File manifestFile = new File(directory, "plugin.json");
        if (!manifestFile.isFile()) {
            return null;
        }
        PluginManifest manifest = json.readValue(manifestFile, PluginManifest.class);
        if (manifest.id == null || manifest.id.isEmpty()) {
            manifest.id = directory.getName();
        }
        return manifest;
    }

    /** 读取**归档**（jar/zip）插件内的 `plugin.json`；没有清单返回 null。 */
    public PluginManifest readManifestFromArchive(File archive, String fallbackId) {
        try (ZipFile zip = new ZipFile(archive)) {
            ZipEntry entry = zip.getEntry("plugin.json");
            if (entry == null) {
                return null;
            }
            try (InputStream input = zip.getInputStream(entry)) {
                PluginManifest manifest = json.readValue(input, PluginManifest.class);
                if (manifest.id == null || manifest.id.isEmpty()) {
                    manifest.id = fallbackId;
                }
                return manifest;
            }
        } catch (IOException ex) {
            throw new IllegalStateException("读取插件包失败：" + archive.getName() + " -> " + ex.getMessage(), ex);
        }
    }

    /** 装载**目录**插件：处理器类由应用类加载器加载（开发态 `app/plugins` 作源码根编译进来）。 */
    public LoadedPlugin load(File directory, PluginManifest manifest) {
        LoadedPlugin plugin = new LoadedPlugin();
        plugin.manifest = manifest;
        plugin.directory = directory;
        return plugin;
    }

    /**
     * 装载 **Java 插件 jar**：用独立类加载器（父 = 应用类加载器）加载其中的类。
     *
     * <p>无依赖的插件用这个；有依赖的用
     * {@link #loadJavaArchive(File, PluginManifest, ClassLoader)}（父 = 依赖插件的类加载器，S-233）。</p>
     */
    public LoadedPlugin loadJavaArchive(File archive, PluginManifest manifest) {
        return loadJavaArchive(archive, manifest, null);
    }

    /**
     * 装载 **Java 插件 jar**：用独立类加载器加载其中的类。
     *
     * <p><b>父加载器可指定</b>（S-233）：jar 态下各插件的类**互相看不见**——
     * 要让 A 插件能 {@code import} B（公共组件）的类，B 的类加载器必须作 A 的父加载器。
     * 调用方（{@code PluginRuntime}）按 {@code requires} 拓扑排序后串起来。</p>
     *
     * @param archive 插件包
     * @param manifest 清单
     * @param parent 父类加载器；{@code null} = 应用类加载器（无依赖的插件）
     */
    public LoadedPlugin loadJavaArchive(File archive, PluginManifest manifest, ClassLoader parent) {
        LoadedPlugin plugin = new LoadedPlugin();
        plugin.manifest = manifest;
        plugin.directory = archive;
        try {
            URL url = archive.toURI().toURL();
            ClassLoader loader = parent == null ? PluginLoader.class.getClassLoader() : parent;
            plugin.classLoader = new URLClassLoader(new URL[]{url}, loader);
        } catch (Exception ex) {
            throw new IllegalStateException("无法加载插件包：" + archive.getName() + " -> " + ex.getMessage(), ex);
        }
        return plugin;
    }

    /**
     * 按清单里的**原值**查插件的 {@code handlerKeys} 表；查不到返回 {@code null}（调用方走 FQCN 反射）。
     *
     * <p>表**惰建**：第一次查时按清单实例化并就地回填，之后零成本。清单没声明这段时
     * 建出来是空表（之后每次查都直接返回 null，不再重复解析）。</p>
     *
     * <p>**不做 FQCN → 短 key 的机械转换**：短 key 是人写的语义名（{@code ops.host}、
     * {@code defect.list}），从类名推导不出同一个串，转换只会永远查不到。故只认「原样命中」，
     * 其余值（含所有 FQCN）交给反射兜底——见 {@link PluginSupport}。</p>
     */
    private Object lookupHandlerKey(LoadedPlugin plugin, String rawHandler) {
        if (plugin.handlerKeys == null) {
            plugin.handlerKeys = PluginSupport.handlerKeys(plugin.manifest, plugin);
        }
        return plugin.handlerKeys.get(rawHandler);
    }

    /**
     * 由路由条目得到一个处理函数实例：普通接口实现 {@link ApiHandler}，流式（SSE）接口实现
     * {@link com.bb_docs.hermitix.orbit.spi.SseHandler}——两者都收，由请求处理器按类型分派。
     *
     * <p>{@code handler} 支持两种写法（见 {@link PluginSupport}）：短 key（查 {@code handlerKeys} 表）
     * 或 Java 全限定类名（反射）。短 key 优先，查不到再按 FQCN 兜底。</p>
     */
    public Object routeHandlerFor(LoadedPlugin plugin, Map<String, Object> route) {
        Object handlerClass = route.get("handler");
        if (handlerClass == null || handlerClass.toString().isEmpty()) {
            throw new IllegalStateException("插件 " + plugin.manifest.id + " 的路由缺少 handler：" + route);
        }
        Object registered = lookupHandlerKey(plugin, handlerClass.toString());
        Object instance = registered != null ? registered : instantiate(plugin, handlerClass.toString());
        if (!(instance instanceof ApiHandler) && !(instance instanceof com.bb_docs.hermitix.orbit.spi.SseHandler)) {
            throw new IllegalStateException("处理器未实现 ApiHandler 或 SseHandler：" + handlerClass);
        }
        return instance;
    }

    /**
     * 由钩子条目得到一个 {@link HookHandler}。{@code handler} 支持短 key / FQCN 两种写法。
     *
     * @see #routeHandlerFor
     */
    public HookHandler hookHandlerFor(LoadedPlugin plugin, Map<String, Object> hook) {
        Object handlerClass = hook.get("handler");
        if (handlerClass == null || handlerClass.toString().isEmpty()) {
            throw new IllegalStateException("插件 " + plugin.manifest.id + " 的钩子缺少 handler：" + hook);
        }
        Object registered = lookupHandlerKey(plugin, handlerClass.toString());
        Object instance = registered != null ? registered : instantiate(plugin, handlerClass.toString());
        if (!(instance instanceof HookHandler)) {
            throw new IllegalStateException("钩子处理器未实现 HookHandler：" + handlerClass);
        }
        return (HookHandler) instance;
    }

    /**
     * 由事件条目得到一个 {@link EventHandler}。{@code handler} 支持短 key / FQCN 两种写法。
     *
     * @see #routeHandlerFor
     */
    public EventHandler eventHandlerFor(LoadedPlugin plugin, Map<String, Object> entry) {
        Object handlerClass = entry.get("handler");
        if (handlerClass == null || handlerClass.toString().isEmpty()) {
            throw new IllegalStateException("插件 " + plugin.manifest.id + " 的事件缺少 handler：" + entry);
        }
        Object registered = lookupHandlerKey(plugin, handlerClass.toString());
        Object instance = registered != null ? registered : instantiate(plugin, handlerClass.toString());
        if (!(instance instanceof EventHandler)) {
            throw new IllegalStateException("事件处理器未实现 EventHandler：" + handlerClass);
        }
        return (EventHandler) instance;
    }

    /**
     * 由定时任务条目得到一个 {@link ScheduledTaskHandler}。{@code handler} 支持短 key / FQCN 两种写法。
     *
     * @see #routeHandlerFor
     */
    public ScheduledTaskHandler scheduledTaskHandlerFor(LoadedPlugin plugin, Map<String, Object> task) {
        Object handlerClass = task.get("handler");
        if (handlerClass == null || handlerClass.toString().isEmpty()) {
            throw new IllegalStateException("插件 " + plugin.manifest.id + " 的定时任务缺少 handler：" + task);
        }
        Object registered = lookupHandlerKey(plugin, handlerClass.toString());
        Object instance = registered != null ? registered : instantiate(plugin, handlerClass.toString());
        if (!(instance instanceof ScheduledTaskHandler)) {
            throw new IllegalStateException("定时任务处理器未实现 ScheduledTaskHandler：" + handlerClass);
        }
        return (ScheduledTaskHandler) instance;
    }

    /** 加载并实例化插件包里的类。 */
    private Object instantiate(LoadedPlugin plugin, String className) {
        try {
            Class<?> clazz = plugin.classLoader.loadClass(className);
            return clazz.getDeclaredConstructor().newInstance();
        } catch (RuntimeException | Error ex) {
            throw ex;
        } catch (Exception ex) {
            throw new IllegalStateException(
                    "实例化插件类失败：" + plugin.manifest.id + "/" + className + " -> " + ex.getMessage(), ex);
        }
    }
}

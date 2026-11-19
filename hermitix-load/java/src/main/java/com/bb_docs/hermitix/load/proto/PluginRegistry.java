package com.bb_docs.hermitix.load.proto;

import java.io.IOException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 插件注册表：扫目录、加载插件、按驱动名提供。
 *
 * <p><b>双轨</b>（2026-11-17 拍板全协议 jar 化，见 docs/协议插件/插件方案.md）：
 * <ul>
 *   <li>{@code .dll}（大小写不敏感）——C ABI 直载（FFM），存量协议的存量形态；</li>
 *   <li>{@code .jar}——jar SPI（ServiceLoader），协议插件的目标形态。</li>
 * </ul>
 * 两条轨道产出同一接缝 {@link DriverHandle}，PluginSession / Runner 无感知。
 * 每个 DLL 协议按批次重写成 jar 后从插件目录摘除；全部摘完即可删除 dll 分支
 * ——这就是 C ABI 的退役路径，不需要额外的桥接插件（注册表本身即桥）。
 *
 * <p>规则沿用 Go 侧 proto.LoadPlugins：
 * <ul>
 *   <li>加载失败<b>只跳过并记账</b>，不让整个引擎起不来——一个坏插件不该让好协议也用不了；</li>
 *   <li>驱动名冲突以先加载者为准并记账（静默覆盖会让其中一个莫名不生效）。</li>
 * </ul>
 *
 * <p>本类是线程安全的只读视图：加载完就不再变。
 */
public final class PluginRegistry {

    /** 插件目录的默认名（相对仓库根 / 可执行文件目录）。 */
    public static final String PLUGIN_DIR = "plugins";

    private final Map<String, DriverHandle> byName = new LinkedHashMap<>();
    /** 驱动名 → 来源（"dll" / "jar"），诊断与后续 /api/plugins 用。 */
    private final Map<String, String> kinds = new LinkedHashMap<>();
    private final Map<String, String> skipped = new LinkedHashMap<>();

    private PluginRegistry() {
    }

    /**
     * 从目录加载全部插件。目录不存在时得到空注册表（不是错误——
     * 用户可能一个插件都没装）。
     */
    public static PluginRegistry loadFrom(Path dir) {
        PluginRegistry r = new PluginRegistry();
        if (dir == null || !Files.isDirectory(dir)) {
            return r;
        }
        try (DirectoryStream<Path> ds = Files.newDirectoryStream(dir)) {
            for (Path p : ds) {
                if (!Files.isRegularFile(p)) {
                    continue;
                }
                String fn = p.getFileName().toString();
                String ext = fn.substring(fn.lastIndexOf('.') + 1).toLowerCase();
                if (ext.equals("dll")) {
                    loadDll(r, p, fn);
                } else if (ext.equals("jar")) {
                    loadJar(r, p, fn);
                }
                // 其它扩展名（如 .txt）不认识,不记账也不报错。
            }
        } catch (IOException e) {
            // 目录读不了 = 没有插件可用,而不是崩。
        }
        return r;
    }

    private static void loadDll(PluginRegistry r, Path p, String fn) {
        try {
            PluginDriver d = PluginDriver.load(p);
            if (r.byName.containsKey(d.name())) {
                r.skipped.put(fn, "驱动名 " + d.name() + " 已被占用（重名）");
                return;
            }
            r.byName.put(d.name(), d);
            r.kinds.put(d.name(), "dll");
        } catch (Exception e) {
            // 坏插件只记账:不让一个 DLL 让整个引擎起不来。
            String why = String.valueOf(e.getMessage()).lines().findFirst()
                    .orElse(e.getClass().getSimpleName());
            r.skipped.put(fn, why);
        }
    }

    private static void loadJar(PluginRegistry r, Path p, String fn) {
        try {
            for (JarPluginDriver d : JarPluginDriver.loadAll(p)) {
                if (r.byName.containsKey(d.name())) {
                    r.skipped.put(fn + "[" + d.name() + "]", "驱动名 " + d.name() + " 已被占用（重名）");
                    continue;
                }
                r.byName.put(d.name(), d);
                r.kinds.put(d.name(), "jar");
            }
        } catch (Exception e) {
            String why = String.valueOf(e.getMessage()).lines().findFirst()
                    .orElse(e.getClass().getSimpleName());
            r.skipped.put(fn, why);
        }
    }

    public boolean has(String driverName) {
        return byName.containsKey(driverName);
    }

    public DriverHandle get(String driverName) {
        return byName.get(driverName);
    }

    public java.util.Set<String> names() {
        return byName.keySet();
    }

    public int size() {
        return byName.size();
    }

    /** 来源（"dll" / "jar"）；未知驱动名返回 null。 */
    public String kindOf(String driverName) {
        return kinds.get(driverName);
    }

    /** 被跳过的插件与原因（诊断：装了却没生效时先看这里）。 */
    public Map<String, String> skipped() {
        return skipped;
    }
}

package com.bb_docs.hermitix.load.params;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 参数加载器：为虚拟用户提供参数取值（本地文件通道）。
 *
 * <p>与 Go 版 {@code internal/params.Loader} 的本地通道对应：
 * TDM 集中取数通道在 Java 侧<b>刻意未接</b>——阶段 4 的清单里它是
 * "本地参数化通道"，TDM 属于分布式阶段的装配。遇到 {@code tdm.} 前缀
 * 的参数一律给明确错误，而不是静默走本地通道（那会让"以为是集中
 * 管理的数据"实际用的是脚本目录里的旧文件——Go 侧同一条纪律）。
 *
 * <p>线程安全：多个虚拟用户并发取数，每个用户持有独立的 Slot。
 */
public final class Loader {

    /**
     * 参数未声明（场景的 params 里没有它）。
     *
     * <p><b>为什么要单独一类</b>：调用方要区分"没配"（给默认值是合理的，
     * 与 Go 的"未配置时不报错"一致）和"配了但取数失败"（必须报出来——
     * 吞掉它会让脚本拿到空 string 继续跑，而空值会让服务端收到一个
     * 难懂的错误）。用 RuntimeException 兜不住这个区分，因为
     * IllegalStateException 也是它。
     */
    public static final class NoSuchParam extends IllegalStateException {
        public NoSuchParam(String name) {
            super("参数未声明或未加载: " + name);
        }
    }

    /** 数据文件按场景所在目录解析（与 Go 版 ScenarioPath 的规则一致）。 */
    private final Path baseDir;

    /** 场景声明的参数（name → 声明）。 */
    private final Map<String, ParamDecl> decls = new ConcurrentHashMap<>();

    /** 已解析的数据文件内容缓存（按声明里的相对路径）。 */
    private final Map<String, List<String>> fileCache = new ConcurrentHashMap<>();

    /** slots[userID][name] = Slot。 */
    private final Map<Integer, Map<String, Slot>> slots = new ConcurrentHashMap<>();

    /** 参数声明（最小形状，不依赖 scenario 包——保持 params 自洽可测）。 */
    public static final class ParamDecl {
        public final String name;
        public final String file;
        public final String strategy;

        public ParamDecl(String name, String file, String strategy) {
            this.name = name;
            this.file = file;
            this.strategy = (strategy == null || strategy.isEmpty()) ? "sequential" : strategy;
        }
    }

    /** TDM 通道的标识前缀（与 Go 的 params.TDMPrefix 一致）。 */
    public static final String TDM_PREFIX = "tdm.";

    /**
     * TDM 通道的取值源。窄接口而非直接依赖 tdm 包：Loader 只关心
     * "取一条、还一条"，而"怎么跟 TDM 说话"属装配层（Go 的
     * params.TDMSource 同一条理由——让测试能替换）。
     */
    public interface TdmSource {
        /** 取一条记录（字段名 → 值）。 */
        java.util.Map<String, String> acquire(int userId, String set);

        /** 归还未使用的数据。 */
        void release(int userId, String set);
    }

    /** TDM 源；null 表示未装配。 */
    private volatile TdmSource tdm;

    /** 装配 TDM 通道。未装配时取 tdm. 参数会得到明确错误，而不是静默走本地通道。 */
    public void setTdm(TdmSource src) {
        this.tdm = src;
    }

    /**
     * 从 TDM 取一个值。
     *
     * <p>取到的是 map（多字段），这里按<b>字段名排序后取第一个</b>——
     * map 遍历顺序不定，不排序会让同一份数据在不同进程返回不同字段
     * （Go 的 slotFromTDM 同一条）。
     */
    private String slotFromTdm(int userID, String name) {
        TdmSource src = this.tdm;
        if (src == null) {
            throw new IllegalStateException("参数 " + name
                    + " 走 TDM 通道但未装配 TDM 数据源（检查场景的 params.source: tdm）");
        }
        String set = name.substring(TDM_PREFIX.length());
        java.util.Map<String, String> rec = src.acquire(userID, set);
        if (rec == null || rec.isEmpty()) {
            throw new IllegalStateException("TDM 数据集 " + set + " 返回了空记录");
        }
        java.util.List<String> keys = new java.util.ArrayList<>(rec.keySet());
        java.util.Collections.sort(keys);
        return rec.get(keys.get(0));
    }

    public Loader(Path baseDir, List<ParamDecl> decls) {
        this.baseDir = baseDir;
        for (ParamDecl d : decls) {
            this.decls.put(d.name, d);
        }
    }

    /**
     * 取一个参数值。userID 决定用哪份游标。
     *
     * @return 取值；unique 耗尽时仍返回值（见 {@link Slot#next()}），
     *         是否耗尽用 {@link #exhausted(String)} 单独查
     */
    public String slot(int userID, String name, String strategy) {
        if (name.startsWith(TDM_PREFIX)) {
            // TDM 通道:取值策略由 TDM 侧管理(hermitix-load 不管
            // sequential/random/unique),这里只负责"取一条、缓存、归还"。
            return slotFromTdm(userID, name);
        }
        ParamDecl decl = decls.get(name);
        if (decl == null) {
            throw new NoSuchParam(name);
        }

        Map<String, Slot> per = slots.computeIfAbsent(userID, k -> new ConcurrentHashMap<>());
        Slot s = per.get(name);
        if (s == null) {
            List<String> values = valuesOf(decl);
            s = new Slot(name, strategy != null && !strategy.isEmpty() ? strategy : decl.strategy, values);
            per.put(name, s);
        }
        return s.next();
    }

    /** unique 池是否已耗尽（压测结果里"唯一账号重复"的标志）。 */
    public boolean exhausted(int userID, String name) {
        Map<String, Slot> per = slots.get(userID);
        if (per == null) {
            return false;
        }
        Slot s = per.get(name);
        return s != null && s.exhausted();
    }

    private List<String> valuesOf(ParamDecl decl) {
        List<String> cached = fileCache.get(decl.file);
        if (cached != null) {
            return cached;
        }
        Path p = Paths.get(decl.file);
        if (!p.isAbsolute()) {
            p = baseDir.resolve(decl.file);
        }
        String content;
        try {
            content = Files.readString(p, StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new IllegalStateException("读取参数文件失败: " + p + " — " + e.getMessage());
        }
        List<String> values;
        String lower = p.getFileName().toString().toLowerCase();
        if (lower.endsWith(".csv")) {
            values = ParseCSV.parse(content);
        } else {
            values = ParseDat.parse(content);
        }
        fileCache.put(decl.file, values);
        return values;
    }
}
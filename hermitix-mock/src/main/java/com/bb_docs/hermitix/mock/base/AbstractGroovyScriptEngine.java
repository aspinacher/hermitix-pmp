package com.bb_docs.hermitix.mock.server.base;

import groovy.lang.GroovyClassLoader;
import org.codehaus.groovy.control.CompilerConfiguration;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * Groovy 脚本引擎抽象基类（Zip 包模式）。
 *
 * <p>核心职责：
 * <ul>
 *   <li>交易组 zip 包的解压、校验（mtime + SHA-256）、热加载</li>
 *   <li>组隔离：每组独立 {@link GroovyClassLoader}，父级为应用类加载器</li>
 *   <li>公共资源：_common.zip 解压后的 lib/*.jar 与源目录，所有组共享</li>
 *   <li>transaction.yaml 解析与路由注册（脚本惰性编译，首次请求时编译）</li>
 * </ul>
 *
 * <p>子类需实现协议特定的路由匹配逻辑：
 * <ul>
 *   <li>HTTP：基于 path + method 的 REST 路由（见 engine/http）</li>
 *   <li>TCP：基于 cmdId / routeKey / connection 的协议路由（见 engine/tcp）</li>
 * </ul>
 */
public abstract class AbstractGroovyScriptEngine {

    private static final Logger log = LoggerFactory.getLogger(AbstractGroovyScriptEngine.class);
    private static final String CONFIG_FILE = "transaction.yaml";
    /** 组内扩展 jar 所在子目录名。 */
    private static final String LIB_DIR = "lib";
    /** 公共资源 zip 文件名与解压目录名。 */
    private static final String COMMON_NAME = "_common";
    private static final String GROUP_ZIP_SUFFIX = ".zip";
    /** 解压**工作目录**（相对脚本根）：引擎把 zip 解到这里，**绝不触碰脚本根下的源目录**——
     *  仓库里 `<组名>/` 可能是已提交的源；若解压目录与它同名，热加载的「清目录再解压」会误删源文件。 */
    private static final String UNPACK_DIR = ".unpacked";

    private final Path scriptRootDir;
    protected final Yaml yaml = new Yaml(new SafeConstructor(new LoaderOptions()));
    /** 编译配置：构建一次，供所有组加载器共享。 */
    protected final CompilerConfiguration compilerConfig;

    private final ScheduledExecutorService reloadScheduler = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "groovy-script-reload");
        t.setDaemon(true);
        return t;
    });
    private final AtomicBoolean hotReloadEnabled = new AtomicBoolean(true);
    /** 热加载是否**已启动**（幂等：重复 startHotReload 不重复排期——TCP 多端口共享引擎时尤其重要）。 */
    private final AtomicBoolean hotReloadStarted = new AtomicBoolean(false);
    private volatile long scanIntervalSeconds = 5;
    /** 已告警过的「组内 codec 不一致」签名（T-2），只告警一次，别每轮扫描刷屏。 */
    private final Set<String> warnedCodecGroups = ConcurrentHashMap.newKeySet();

    /** 组缓存：groupName -> Group。 */
    protected final Map<String, Group> groups = new ConcurrentHashMap<>();
    /** zip 校验和缓存：zipPath -> checksum，用于检测内容变更。 */
    private final Map<Path, String> zipChecksums = new ConcurrentHashMap<>();
    /** zip 修改时间缓存：zipPath -> mtime，避免每次计算 SHA-256。 */
    private final Map<Path, Long> zipMtimes = new ConcurrentHashMap<>();
    private EndpointListener endpointListener;
    /** 监控指标（可选，由 Starter 注入）：组被卸载时遗忘其时间序列，避免 /metrics 残留僵尸序列。 */
    private volatile Metrics metrics;
    /** 上次通知的端点签名：仅在端点集实际变化时才通知监听器（否则每轮热扫描都重建/刷日志）。 */
    private volatile String lastEndpointSignature;
    /** 脚本静态校验模式（解压后、加载前扫描 Groovy 是否合规）；默认 strict（不合规拒绝加载）。 */
    private volatile ScriptValidator.Mode validationMode = ScriptValidator.Mode.STRICT;
    /** 组级会话 TTL（秒，<=0 = 不过期）：传给 {@code createGroup} 建的组；Starter 从配置读。 */
    private volatile long sessionTtlSeconds = 1800;
    /** 文件存取（M01）：进程级共享实例；Starter 按配置的 fileRoot 创建并注入各组。 */
    private volatile RootedFileStore fileStore;
    /** 文件根绝对路径（《13》参数化文件也以此为根；建组时注入 Group）。 */
    private volatile java.nio.file.Path fileRootPath;

    protected AbstractGroovyScriptEngine(String scriptRootDir) {
        this.scriptRootDir = Paths.get(scriptRootDir).toAbsolutePath().normalize();
        this.compilerConfig = new CompilerConfiguration();
        this.compilerConfig.setOptimizationOptions(Map.of("indy", true));
        try {
            Files.createDirectories(this.scriptRootDir);
            log.info("Groovy 脚本根目录: {}", this.scriptRootDir);
        } catch (IOException e) {
            log.error("创建脚本目录失败: {}", this.scriptRootDir, e);
        }
    }

    public void setEndpointListener(EndpointListener listener) {
        this.endpointListener = listener;
    }

    /** 注入监控指标（可选）：组被卸载时遗忘其时间序列，避免 /metrics 残留僵尸序列（见 {@link Metrics#forgetGroup}）。 */
    public void setMetrics(Metrics metrics) {
        this.metrics = metrics;
    }

    /** 首次扫描是否已完成（热加载启动即置位）。启动竞态判据用。 */
    public boolean isHotReloadStarted() {
        return hotReloadStarted.get();
    }

    /** 脚本根目录（绝对路径）；协议子类可用于定位自己的附属产物目录。 */
    public Path getScriptRootDir() {
        return scriptRootDir;
    }

    /** 遗忘**全部**组的指标序列（_common.zip 变更/删除 → 各组全量重建时用）。 */
    private void forgetAllGroupMetrics() {
        Metrics m = metrics;
        if (m == null) {
            return;
        }
        for (String name : groups.keySet()) {
            m.forgetGroup(name);
        }
    }

    // ===== 热加载 =====

    /** 启动热加载。首次扫描只注册路由，不编译脚本。**幂等**：重复调用不重复扫描/排期。 */
    public synchronized void startHotReload() {
        if (hotReloadStarted.get()) {
            return; // 已初始化（含初次扫描）——重复调用不再扫描，避免与周期扫描并发（TCP 多端口共享引擎）
        }
        // **初次扫描总是执行**：热加载开关关的是**周期**扫描，而非初次加载——否则
        // scanIntervalSeconds=0 时连路由都不注册、TCP 端口永不绑定（HTTP/MQ 也无路由）。
        safeScan();
        hotReloadStarted.set(true);
        if (!hotReloadEnabled.get()) {
            log.info("Groovy 脚本热加载已关闭（仅执行初次扫描）");
            return;
        }
        try {
            reloadScheduler.scheduleAtFixedRate(this::safeScan, scanIntervalSeconds, scanIntervalSeconds, TimeUnit.SECONDS);
        } catch (RejectedExecutionException e) {
            // 调度器已关（stopHotReload 后不可复用）——不抛，仅告警（引擎生命周期=进程，正常不触发）
            log.warn("热加载调度器已关闭，无法启动周期扫描: {}", e.toString());
            return;
        }
        log.info("Groovy 脚本热加载已启动 (间隔: {}s, 首次请求时惰性编译)", scanIntervalSeconds);
    }

    /** 热扫描的安全包装：任何异常都就地捕获——{@code scheduleAtFixedRate} 一旦任务抛出就**永久取消**后续调度。 */
    private void safeScan() {
        try {
            scanAll();
        } catch (Throwable t) {
            log.error("热扫描失败（本轮跳过，下轮继续）", t);
        }
    }

    /** 停止热加载。 */
    public void stopHotReload() {
        hotReloadEnabled.set(false);
        hotReloadStarted.set(false);
        reloadScheduler.shutdown();
        try {
            if (!reloadScheduler.awaitTermination(5, TimeUnit.SECONDS)) {
                reloadScheduler.shutdownNow();
            }
        } catch (InterruptedException e) {
            reloadScheduler.shutdownNow();
            Thread.currentThread().interrupt();
        }
        log.info("Groovy 脚本热加载已停止");
    }

    /** 释放所有组类加载器并清空缓存（进程/测试退出时调用，避免 Windows 锁定 jar 文件无法删除）。 */
    public void close() {
        stopHotReload();
        for (Group group : groups.values()) {
            try {
                group.close();
            } catch (Exception e) {
                log.warn("关闭组 '{}' 的类加载器失败", group.name, e);
            }
        }
        groups.clear();
        zipChecksums.clear();
        zipMtimes.clear();   // 一并清 mtime 缓存：否则 close 后再 scanAll 会命中「mtime 未变」快速路径跳过重建
        log.info("Groovy 脚本引擎已关闭");
    }

    public void setScanIntervalSeconds(long seconds) {
        this.scanIntervalSeconds = seconds;
    }

    /** 设置脚本静态校验模式（strict / warn / off），见 {@link ScriptValidator}。 */
    public void setScriptValidationMode(ScriptValidator.Mode mode) {
        this.validationMode = mode != null ? mode : ScriptValidator.Mode.STRICT;
    }

    /** 设置组级会话 TTL（秒，<=0 = 不过期）；须在热扫描建组前调用（建组时固化进组）。 */
    public void setSessionTtlSeconds(long seconds) {
        this.sessionTtlSeconds = seconds;
    }

    /** 设置文件存取根（M01）：Starter 从 {@code hermitix.fileRoot} 读后调用；建组时传给组。 */
    public void setFileRoot(String fileRoot) {
        java.nio.file.Path root = java.nio.file.Paths.get(fileRoot != null ? fileRoot : "files")
            .toAbsolutePath().normalize();
        this.fileRootPath = root;
        this.fileStore = new RootedFileStore(root);
    }

    /** 当前校验模式名（小写，供启动日志）。 */
    public String scriptValidationName() {
        return validationMode.name().toLowerCase(java.util.Locale.ROOT);
    }

    /**
     * 对**刚解压到临时目录、尚未启用**的脚本做静态合规校验（见 {@link ScriptValidator}）。
     *
     * <p>在 STRICT 模式下不合规即抛 {@link ScriptValidator.ScriptValidationException}——由调用方
     * 捕获后**保留旧内容**（跟坏包同一路径）；WARN 模式仅告警放行；OFF 模式直接跳过。
     */
    private void validateExtracted(Path dir, String what) {
        if (validationMode == ScriptValidator.Mode.OFF) {
            return;
        }
        List<ScriptValidator.Violation> violations = ScriptValidator.validateDir(dir);
        if (violations.isEmpty()) {
            return;
        }
        String detail = ScriptValidator.format(violations);
        if (validationMode == ScriptValidator.Mode.STRICT) {
            throw new ScriptValidator.ScriptValidationException(
                "脚本校验未通过（" + what + "，共 " + violations.size() + " 处）：\n" + detail, violations);
        }
        log.warn("脚本校验告警（{}，warn 模式放行，共 {} 处）：\n{}", what, violations.size(), detail);
    }

    public void setHotReloadEnabled(boolean enabled) {
        this.hotReloadEnabled.set(enabled);
    }

    // ===== 扫描 =====

    /** 扫描脚本根目录：先处理 _common.zip，再逐个处理组 zip，最后清理消失的组并通知端点变更。 */
    public void scanAll() {
        if (!Files.isDirectory(scriptRootDir)) {
            return;
        }
        processCommonZip();
        Set<String> presentGroups = new HashSet<>();
        boolean listed = false;
        try (var zipFiles = Files.list(scriptRootDir)) {
            for (Path p : zipFiles.toList()) {
                String name = p.getFileName().toString();
                if (!name.endsWith(GROUP_ZIP_SUFFIX) || name.startsWith(COMMON_NAME)) {
                    continue;
                }
                String gn = groupNameOf(name);
                if (!isValidGroupName(gn)) {
                    continue;   // 非法组名（空/含路径分隔/`.`·`..`）直接跳过，别波及脚本根或父目录
                }
                presentGroups.add(gn);
                processGroupZip(p);
            }
            listed = true;
        } catch (IOException e) {
            log.warn("扫描脚本根目录失败", e);
        }
        if (listed) {
            pruneMissingGroups(presentGroups);
        }
        // **组内变更复查**：zip 未变时 processGroupZip 会提前 return，
        // 于是「zip 已解压、之后直接改 .unpacked/<组>/<交易>/ 里的脚本」这条路
        // 永远不会被走到——checkAndReload 写了却没人调。
        // 在此对**已加载的组**补一次目录级复查，让这条路真正活起来。
        rescanLoadedGroups();
        rebuildIndexes();
        notifyEndpointChange();
    }

    /** 对已加载的组跑一次「解压目录级」复查（zip 未变时的那条路）。 */
    private void rescanLoadedGroups() {
        for (Group group : List.copyOf(groups.values())) {
            try {
                if (Files.isDirectory(group.getUnpackDir())) {
                    scanUnpackedGroup(group);
                }
            } catch (Exception e) {
                // 单组失败不能拖垮整轮扫描（后续组仍要复查）
                log.warn("复查组 '{}' 的解压目录失败", group.name, e);
            }
        }
    }

    /**
     * 扫描后重建协议路由索引的钩子（默认空实现）。
     *
     * <p>为什么要有它：HTTP/MQ/TCP 三个引擎原本各自写一份**逐字相同**的
     * {@code scanAll() { super.scanAll(); rebuildIndex(); }} 覆盖（滑动窗口查重发现）——
     * 三处同样的包裹，将来改扫描流程（比如加一步）要惦记着三处都别漏。
     * 收敛成钩子后，协议只需实现自己的 {@code rebuildIndex} 内容。
     *
     * <p>空转的代价为零：PROXY/JOB 两个引擎本来就没有索引，走默认实现。
     */
    protected void rebuildIndexes() {
        // 默认无索引可建
    }

    /**
     * 清理「消失的组」（L-3，《平台公共/02》§6）：zip 被删 ⇒ 卸载组并清其校验/时间缓存。
     *
     * <p>不清缓存的话，**同名 zip 再放回来且内容一致**会被 {@link #isZipChanged} 判为「未变」而
     * 永不加载；不清组的话，被删组的交易路由会一直残留。
     */
    private void pruneMissingGroups(Set<String> presentGroups) {
        for (String name : new ArrayList<>(groups.keySet())) {
            if (presentGroups.contains(name)) {
                continue;
            }
            Group gone = groups.remove(name);
            if (gone != null) {
                try {
                    gone.close();
                } catch (Exception e) {
                    log.warn("关闭组 '{}' 的类加载器失败", name, e);
                }
                Metrics m = metrics;
                if (m != null) {
                    m.forgetGroup(name);
                }
                log.info("组 zip 已移除，卸载组: {}", name);
            }
        }
        zipChecksums.keySet().removeIf(p -> !Files.exists(p));
        zipMtimes.keySet().removeIf(p -> !Files.exists(p));
    }

    /** 处理单个组 zip：未变更则跳过；变更则关闭旧类加载器、覆盖解压、建新类加载器并注册交易。 */
    private void processGroupZip(Path groupZip) {
        String groupName = groupNameOf(groupZip.getFileName().toString());
        if (!isValidGroupName(groupName)) {
            log.warn("忽略非法的组 zip 名（空/含路径分隔/`.`·`..` 会波及脚本根或父目录）: {}", groupZip.getFileName());
            return;
        }
        Path staging = null;
        try {
            if (!isZipChanged(groupZip)) {
                return;
            }

            Path unpackRoot = scriptRootDir.resolve(UNPACK_DIR);
            Path unpackDir = unpackRoot.resolve(groupName);
            staging = unpackRoot.resolve(groupName + ".staging-" + System.nanoTime());

            // **先解压到临时目录**：坏包在 extractZip 就地失败——此时旧组仍在 map、加载器未关，
            // **毫发无损**、继续服务；校验和也不推进，下轮重试即可。
            // （此前先关旧加载器 + 删旧目录再解压，坏包会把正在服务的组永久打成「加载器已关 + 源已删」。）
            deleteRecursively(staging);
            extractZip(groupZip, staging);

            // **解压后、启用前**做静态合规校验（语法 / 死循环 / 危险调用）：不合规（strict）即抛出，
            // 由外层 catch 清掉 staging——旧组仍在 map、加载器未关、**毫发无损**，跟坏包同一条安全路径。
            validateExtracted(staging, "组 '" + groupName + "'");

            // 解压成功才动旧组：关旧加载器 → 换目录 → 建新组 → **原子替换** map（map 中始终有该组名）
            Group existing = groups.get(groupName);
            if (existing != null) {
                try {
                    existing.close();
                } catch (Exception e) {
                    log.warn("关闭组 '{}' 的旧类加载器失败", groupName, e);
                }
            }
            deleteRecursively(unpackDir);
            Files.move(staging, unpackDir);   // 同卷目录改名；避免「覆盖写入不删残留」导致「删掉的交易还活着」
            staging = null;
            Group group = createGroup(groupName, unpackDir);
            groups.put(groupName, group);
            // 旧组交易的指标序列已无意义（交易对象/脚本全换）——先遗忘再重建，避免残留僵尸序列。
            // 放在 put 之后：组名不变，若新组与旧组交易同名，新序列由后续 record 重新累计。
            Metrics m = metrics;
            if (m != null) {
                m.forgetGroup(groupName);
            }
            updateZipChecksum(groupZip);

            scanUnpackedGroup(group);
            log.info("处理组 zip: {} (解压到 {})", groupZip.getFileName(), unpackDir);
        } catch (Exception e) {
            // 不只 IOException：zip-slip 的 SecurityException、坏包引发的 RuntimeException 等
            // 若逃出会中断整轮扫描（其余组不注册、端点变更不通知、校验和也不推进 → 每轮重试失败）
            log.error("处理组 zip 失败: {}", groupZip, e);
            if (staging != null) {
                deleteRecursively(staging);   // 清掉解压中途失败的临时目录；旧组未受影响
            }
        }
    }

    /** 组名：去掉 .zip 后缀（substring 而非 replace-all，避免文件名内部含后缀时被误替换）。 */
    private static String groupNameOf(String fileName) {
        return fileName.endsWith(GROUP_ZIP_SUFFIX)
            ? fileName.substring(0, fileName.length() - GROUP_ZIP_SUFFIX.length()) : fileName;
    }

    /** 组名是否安全：空/含路径分隔/`.`·`..` 会让 unpackDir 指向脚本根或父目录，删除会波及全局。 */
    private static boolean isValidGroupName(String name) {
        return name != null && !name.isBlank()
            && !name.contains("/") && !name.contains("\\")
            && !name.equals(".") && !name.equals("..");
    }

    /** 处理 _common.zip：变更时覆盖解压并清空全部组（下轮扫描以新类加载器重建）。 */
    private void processCommonZip() {
        Path commonZip = scriptRootDir.resolve(COMMON_NAME + GROUP_ZIP_SUFFIX);
        if (!Files.exists(commonZip)) {
            handleCommonDeleted();
            return;
        }
        if (!isZipChanged(commonZip)) {
            return;
        }
        handleCommonChanged(commonZip);
    }

    /** _common.zip 被删除：清理残留的 _common 目录——否则其共享脚本/lib 仍留在磁盘、
     *  组重建时照旧被加进类路径，「删掉的公共脚本还活着」。 */
    private void handleCommonDeleted() {
        Path commonDir = scriptRootDir.resolve(UNPACK_DIR).resolve(COMMON_NAME);
        if (!Files.exists(commonDir)) {
            return;
        }
        for (Group g : groups.values()) {
            try {
                g.close();   // 先关加载器释放 _common/lib jar 句柄
            } catch (Exception e) {
                log.warn("关闭组 '{}' 的类加载器失败", g.name, e);
            }
        }
        forgetAllGroupMetrics();
        groups.clear();
        deleteRecursively(commonDir);
        zipChecksums.keySet().removeIf(AbstractGroovyScriptEngine::isGroupZip);
        zipMtimes.keySet().removeIf(AbstractGroovyScriptEngine::isGroupZip);
        log.info("_common.zip 已移除，清理公共目录并重建各组");
    }

    /** _common.zip 变更：**先解压到 staging 并校验**，通过后才关各组、换目录（坏包时旧资源毫发无损）。 */
    private void handleCommonChanged(Path commonZip) {
        Path staging = null;
        boolean groupsRebuilt = false;   // 组是否已被「关+清」——决定 finally 要不要清组 zip 校验缓存
        try {
            Path unpackRoot = scriptRootDir.resolve(UNPACK_DIR);
            Path commonDir = unpackRoot.resolve(COMMON_NAME);
            staging = unpackRoot.resolve(COMMON_NAME + ".staging-" + System.nanoTime());

            // **先解压到临时目录并校验**：坏包 / 不合规脚本就地失败——此时旧公共资源与各组
            // **毫发无损**、继续服务（此前先关各组 + 清目录再解压，坏包会把各组打成「加载器已关 + 公共源已删」）。
            deleteRecursively(staging);
            extractZip(commonZip, staging);
            validateExtracted(staging, COMMON_NAME);

            // 校验通过才动旧的：**先关各组类加载器**（它们持有 _common/lib/*.jar 的句柄；
            // Windows 上不关就删/覆盖不了），再清目录 + 用新目录顶上。顺序反了会让删除失败 →
            // 整个方法中断 → 校验和永不推进 → 每轮重试失败。
            for (Group g : groups.values()) {
                try {
                    g.close();
                } catch (Exception e) {
                    log.warn("关闭组 '{}' 的类加载器失败", g.name, e);
                }
            }
            forgetAllGroupMetrics();
            groups.clear();
            groupsRebuilt = true;   // 关+清已完成：其后即便失败，也须让下轮重建组

            // _common 同样以 zip 为唯一事实源：先清目录再换新，否则从 _common.zip 删掉的共享脚本/lib
            // 仍残留在磁盘并被加入每个组的类路径（addCommonResources）。
            deleteRecursively(commonDir);
            Files.move(staging, commonDir);
            staging = null;
            updateZipChecksum(commonZip);
            log.info("处理公共 zip: {}", COMMON_NAME);
        } catch (Exception e) {
            log.error("处理公共 zip 失败", e);
            if (staging != null) {
                deleteRecursively(staging);
            }
        } finally {
            // 仅当**组确实被「关+清」**过才清「组 zip」校验缓存（成功、或关组之后才失败）——
            // 否则组已被 close+clear、而校验缓存还在 ⇒ processGroupZip 判「未变」跳过 ⇒ 组永不重建、路由全丢。
            // **失败发生在关组之前**（坏 _common.zip 校验失败）时组毫发无损，不该清：清了会让下轮把所有组
            // 判「变了」而**多余重载**（且 forgetGroup 把组指标计数一并重置）。
            // 注意：不动 common 自己的校验缓存，否则每轮都判它「变了」→ 每轮清一次。
            if (groupsRebuilt) {
                zipChecksums.keySet().removeIf(AbstractGroovyScriptEngine::isGroupZip);
                zipMtimes.keySet().removeIf(AbstractGroovyScriptEngine::isGroupZip);
            }
        }
    }

    /** 是否为「组 zip」（非 {@code _common.zip}）——_common 变更后需强制重扫的正是这些。 */
    private static boolean isGroupZip(Path zipPath) {
        String n = zipPath.getFileName().toString();
        return n.endsWith(GROUP_ZIP_SUFFIX) && !n.startsWith(COMMON_NAME);
    }

    /** 扫描解压后的组目录，逐个交易目录检查并注册路由。 */
    private void scanUnpackedGroup(Group group) {
        int before = group.transactions.size();
        try (var txDirs = Files.list(group.getUnpackDir())) {
            txDirs.filter(Files::isDirectory)
                  .forEach(txDir -> checkAndReload(group, txDir));
        } catch (IOException e) {
            log.warn("扫描解压组目录 '{}' 失败", group.name, e);
        }
        // 「空组」告警：解压成功但一个交易都没注册——最常见原因是 zip 里**多包了一层组名目录**
        //（如 mygroup/pay/... 而非 pay/...，make_archive 类工具的默认行为）。
        // 不提示的话是完全静默的：组在、目录在、就是零路由，排查无从下手。
        if (group.transactions.isEmpty()) {
            log.warn("组 '{}' 解压成功但未注册任何交易——请检查 zip 结构：根层应直接是交易目录"
                + "（pay/transaction.yaml），而非包了一层组名（mygroup/pay/transaction.yaml）", group.name);
        }
    }

    /** 交易目录变更检查：无配置则移除路由；有变更则重新注册（脚本留待访问时编译）。 */
    private void checkAndReload(Group group, Path transactionDir) {
        try {
            String txName = transactionDir.getFileName().toString();
            Path configPath = transactionDir.resolve(CONFIG_FILE);

            if (!Files.exists(configPath)) {
                if (group.transactions.remove(txName) != null) {
                    group.lastModified.remove(txName);
                    log.info("移除交易路由 (缺少 {}): {}/{}", CONFIG_FILE, group.name, txName);
                }
                return;
            }

            long maxModified = latestMtime(transactionDir);
            Long cached = group.lastModified.get(txName);
            if (cached != null && cached >= maxModified) {
                return;
            }
            // **装载前先校验**：这条路（直接改已解压目录）此前绕过了静态校验——
            // 只有 zip 路径调 validateExtracted，于是往 .unpacked/ 里塞一个含
            // System.exit / 死循环的脚本就能绕开 strict。校验口径与 zip 路径完全一致
            // （同一函数、同一三档语义），报错也带 文件:行号。
            //
            // **必须就地捕获、不能往外抛**：调用方是 scanUnpackedGroup 的 forEach，
            // 抛出去会中断整组扫描——同一组里后续的合规交易就再也注册不上了
            // （一个坏脚本瞎掉一整组，比不校验更糟）。
            //
            // **校验不过则不推进 lastModified**：否则坏脚本会被判「已见过了」而静默跳过，
            // 下一轮不再提示——那正是「不通过则给出报错提示」要避免的。
            // **校验不过则卸载该交易**：只 return 而不摘路由的话，旧版本仍留在
            // group.transactions 里被继续调用——用户以为"坏脚本已被拒"，
            // 实际发的还是旧逻辑（安全没生效）。
            try {
                validateExtracted(transactionDir, "交易 '" + group.name + "/" + txName + "'");
            } catch (ScriptValidator.ScriptValidationException ve) {
                log.error("脚本校验未通过，拒绝装载该交易（不影响本组其它交易与其它组）: {}/{} - {}",
                    group.name, txName, ve.getMessage());
                if (group.transactions.remove(txName) != null) {
                    log.warn("已卸载校验未通过的交易: {}/{}（旧路由不再服务）", group.name, txName);
                }
                return;
            }
            registerRoute(group, transactionDir, txName);
            group.lastModified.put(txName, maxModified);
        } catch (IOException e) {
            log.warn("检查交易失败: {}", transactionDir, e);
        }
    }

    /**
     * 取交易目录及**子目录**下所有文件的最大 mtime（递归）。
     *
     * <p>必须递归：脚本可放子目录（`main: sub/main.groovy`，大型交易组常这么组织，
     * `registerRoute` 的 `resolve(mainFile)` 本就支持）。只 list 一级目录时，
     * 子目录里的改动不被察觉——表现为「改了脚本完全不生效」且无任何提示。
     * 实测：现有 20 个交易脚本全都平铺，尚无此用法；但失效方式太静默，故按递归实现。
     */
    private static long latestMtime(Path transactionDir) throws IOException {
        long max = 0;
        try (var files = Files.walk(transactionDir)) {
            for (Path p : files.filter(Files::isRegularFile).toList()) {
                max = Math.max(max, Files.getLastModifiedTime(p).toMillis());
            }
        }
        return max;
    }

    // ===== zip 变更检测与解压 =====

    /** 检查 zip 是否变更：mtime 快速检查 + SHA-256 确认（防只改 mtime 不改内容）。 */
    private boolean isZipChanged(Path zipPath) {
        try {
            long mtime = Files.getLastModifiedTime(zipPath).toMillis();
            Long cachedMtime = zipMtimes.get(zipPath);
            if (cachedMtime != null && mtime == cachedMtime) {
                return false;
            }
            String currentChecksum = computeChecksum(zipPath);
            if (!currentChecksum.equals(zipChecksums.getOrDefault(zipPath, ""))) {
                return true;
            }
            zipMtimes.put(zipPath, mtime);
            return false;
        } catch (IOException | NoSuchAlgorithmException e) {
            log.warn("检查 zip 变更失败: {}", zipPath, e);
            return true; // 出错时当作变更处理，强制重载
        }
    }

    private static String computeChecksum(Path file) throws IOException, NoSuchAlgorithmException {
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        try (var is = Files.newInputStream(file)) {
            byte[] buffer = new byte[8192];
            int read;
            while ((read = is.read(buffer)) > 0) {
                digest.update(buffer, 0, read);
            }
        }
        return HexFormat.of().formatHex(digest.digest());
    }

    private void updateZipChecksum(Path zipPath) {
        try {
            zipChecksums.put(zipPath, computeChecksum(zipPath));
            zipMtimes.put(zipPath, Files.getLastModifiedTime(zipPath).toMillis());
        } catch (IOException | NoSuchAlgorithmException e) {
            log.warn("更新 zip 校验和失败: {}", zipPath, e);
        }
    }

    /** 递归删除目录（不存在则无操作）；删除失败仅告警不中断（宁可残留也别炸掉热加载）。 */
    private static void deleteRecursively(Path dir) {
        if (dir == null || !Files.exists(dir)) {
            return;
        }
        try (var walk = Files.walk(dir)) {
            walk.sorted(Comparator.reverseOrder()).forEach(p -> {
                try {
                    Files.delete(p);
                } catch (IOException e) {
                    log.warn("删除解压残留失败（可能被占用，下次覆盖即可）: {}", p);
                }
            });
        } catch (IOException e) {
            log.warn("清理解压目录失败: {}", dir, e);
        }
    }

    /** 解压 zip 到目标目录（覆盖写入，含 zip-slip 防护）。 */
    private static void extractZip(Path zipPath, Path destDir) throws IOException {
        // 预检：zip 以 `PK` 开头（PK\x03\x04 普通 / PK\x05\x06 空 / PK\x07\x08 分卷）。
        // 非 zip（改名/损坏/截断）会让 ZipInputStream **静默返回 0 条目**、被当成「空 zip」，
        // 从而把目标目录清成一个空组/空公共资源。这里明确失败，交给调用方保留旧内容。
        try (var head = Files.newInputStream(zipPath)) {
            byte[] magic = new byte[4];
            int n = head.readNBytes(magic, 0, 4);
            if (n < 2 || magic[0] != 'P' || magic[1] != 'K') {
                throw new IOException("不是有效的 zip（缺少 PK 头）: " + zipPath.getFileName());
            }
        }
        Files.createDirectories(destDir);
        try (var zis = new ZipInputStream(Files.newInputStream(zipPath))) {
            ZipEntry entry;
            while ((entry = zis.getNextEntry()) != null) {
                Path target = destDir.resolve(entry.getName()).normalize();
                if (!target.startsWith(destDir)) {
                    throw new SecurityException("Zip slip attempt detected: " + entry.getName());
                }
                if (entry.isDirectory()) {
                    Files.createDirectories(target);
                } else {
                    Files.createDirectories(target.getParent());
                    Files.copy(zis, target, StandardCopyOption.REPLACE_EXISTING);
                }
                zis.closeEntry();
            }
        }
    }

    // ===== 组与类加载器 =====

    /** 创建组：独立 GroovyClassLoader（父级为应用类加载器），追加组私有 jar 与公共资源。 */
    protected Group createGroup(String groupName, Path unpackDir) {
        GroovyClassLoader loader = new GroovyClassLoader(getClass().getClassLoader(), compilerConfig);
        addJarsFromDir(loader, unpackDir.resolve(LIB_DIR));
        addCommonResources(loader);
        Group group = new Group(groupName, loader, unpackDir);
        group.setSessionTtlSeconds(sessionTtlSeconds);   // M04：建组时固化 TTL（首次用会话前完成，时序契约见 Group）
        RootedFileStore fs = fileStore;
        if (fs != null) {
            group.setFileStore(fs);   // M01：进程级共享实例（各组引用同一实例）
        }
        java.nio.file.Path root = fileRootPath;
        if (root != null) {
            group.setToolsBaseDir(root);   // 《13》：参数化文件与 M01 同一文件根
        }
        return group;
    }

    /** 公共资源：_common 目录下 lib/*.jar 与源目录（import 时按需编译）。 */
    private void addCommonResources(GroovyClassLoader loader) {
        Path commonDir = scriptRootDir.resolve(UNPACK_DIR).resolve(COMMON_NAME);
        if (!Files.isDirectory(commonDir)) {
            return;
        }
        addJarsFromDir(loader, commonDir.resolve(LIB_DIR));
        try {
            loader.addURL(commonDir.toUri().toURL());
        } catch (Exception e) {
            log.warn("添加公共目录到类路径失败: {}", commonDir, e);
        }
    }

    /** 将目录下所有 *.jar 加入 classloader 类路径。 */
    private static void addJarsFromDir(GroovyClassLoader loader, Path libDir) {
        if (!Files.isDirectory(libDir)) {
            return;
        }
        try (var jars = Files.list(libDir)) {
            jars.filter(p -> p.toString().endsWith(".jar"))
                .forEach(p -> {
                    try {
                        loader.addURL(p.toUri().toURL());
                    } catch (Exception e) {
                        log.warn("添加 lib {} 到类加载器失败", p, e);
                    }
                });
            log.info("已加载扩展 jar: {}", libDir);
        } catch (IOException e) {
            log.warn("扫描 lib 目录失败: {}", libDir, e);
        }
    }

    // ===== 路由注册 =====

    /** 解析 transaction.yaml 并注册路由元数据（不编译脚本）。 */
    protected void registerRoute(Group group, Path transactionDir, String txName) {
        try {
            Map<String, Object> config = yaml.load(Files.readString(transactionDir.resolve(CONFIG_FILE)));
            if (config == null) {
                log.warn("空交易配置: {}", transactionDir.resolve(CONFIG_FILE));
                return;
            }

            String mainFile = str(config, "main");
            String entry = str(config, "entry");
            String routeKey = str(config, "routeKey");
            Integer cmdId = parseInt(config.get("cmdId"), "cmdId");
            Integer port = parseInt(config.get("port"), "port");

            // 交易二选一：`main:`（脚本）或声明式（`response:` / `line:`，见《05-声明式交易》）。
            boolean declarative = config.containsKey("response") || config.containsKey("line");
            if (declarative && !supportsDeclarativeResponse()) {
                log.warn("本协议暂不支持声明式 response:，忽略: {}", transactionDir.resolve(CONFIG_FILE));
                return;
            }
            if (mainFile == null && !declarative) {
                log.warn("无效交易配置 (缺少 main 或 response): {}", transactionDir.resolve(CONFIG_FILE));
                return;
            }
            if (declarative && mainFile != null) {
                log.warn("交易同时声明 main 与 response（二选一），拒绝注册: {}",
                    transactionDir.resolve(CONFIG_FILE));
                return;
            }
            if (mainFile != null && !Files.exists(transactionDir.resolve(mainFile))) {
                log.warn("主脚本不存在，路由未注册: {}", transactionDir.resolve(mainFile));
                return;
            }

            Transaction transaction = createTransaction(group, txName, transactionDir,
                mainFile, entry, cmdId, routeKey, port, config);
            if (transaction == null) {
                // 子类判为无效（如 HTTP 缺 method/path）已各自告警，此处直接跳过——
                // 否则 put(txName, null) 会抛 NPE，被外层的「注册失败」兜成误导性日志
                return;
            }

            // M13：脚本语言单点注入（5 个协议引擎共用的注册路径——此处设一次全覆盖，
            // 无需每个子类构造器逐个透传）。scriptType 非法值在此明确失败（不静默回落）。
            String scriptType = scriptTypeOf(config);
            transaction.setScriptType(scriptType);
            if ("lua".equals(scriptType)) {
                log.info("交易使用 Lua 脚本（M13）: {}/{} main={}", group.name, txName, mainFile);
            }

            // cmdId 须**全局唯一**（L-2，《平台公共/02》§6）：路由按 cmdId 全局匹配
            // （`findTransactionByCmdId` 不看端口），重号会让命中结果取决于遍历顺序而**不确定**——
            // 故**拒绝注册**重号者并记 ERROR（而不是两个都注册、谁先命中听天由命）。
            if (cmdId != null) {
                Transaction clash = findTransactionByCmdId(cmdId);
                if (clash != null) {
                    log.error("cmdId 冲突：{} 已被 {}/{} 占用 —— 拒绝注册 {}/{}"
                            + "（cmdId 须全局唯一，见《平台公共/02》L-2）",
                        cmdId, clash.getGroup(), clash.getName(), group.name, txName);
                    return;
                }
            }

            group.transactions.put(txName, transaction);
            applyGroupInflight(group, config, transactionDir);
            applyFaultConfig(transaction, config, txName);
            warnUnknownKeys(config, group.name, txName);
            // 路由冲突检测：与组内**其它交易**（不同名）比较 —— 同名替换（热加载）不算冲突，
            // 此前拿 put 返回的「同名旧版」比对，故每次重载都误报、而真正的跨名冲突反而漏检。
            for (Transaction other : group.transactions.values()) {
                if (other != transaction && isRouteConflict(other, transaction)) {
                    log.warn("路由冲突: {} 同时被 '{}/{}' 和 '{}/{}' 声明",
                        describeRoute(transaction), other.getGroup(), other.getName(), group.name, txName);
                }
            }
            log.info("注册交易路由: {}/{} (入口: {}, {})", group.name, txName,
                entry == null ? "<run>" : entry, describeRegistration(transaction));
        } catch (Exception e) {
            log.error("注册交易路由失败: {}/{}", group.name, txName, e);
        }
    }

    /**
     * 应用**组级在途上限**（《平台公共/06》§2.2 的 {@code scriptMaxInflight}）。
     *
     * <p>组级键写在 {@code transaction.yaml} 里，但语义是**整个组共用一道闸**。同一组有多个交易
     * 目录、各自都可能写这个键，故取**组内最大值**（“作者给这个组的配额”——多个交易都声明时按最宽的
     * 放行最不容易误伤；取最小会让只配了大值的交易被别人的小值卡住）。
     *
     * <p>缺省（不写）= **0 = 不限制**：只受全局业务池约束，与今天逐字节同路。
     * 组重建时是新 {@link Group} 实例 ⇒ 计数与上限天然重置（无跨次泄漏，见 §4「组上下线」）。
     */
    protected void applyGroupInflight(Group group, Map<String, Object> config, Path transactionDir) {
        Object raw = config.get("scriptMaxInflight");
        if (raw == null) {
            return;
        }
        Integer n = parseInt(raw, "scriptMaxInflight");
        if (n == null || n <= 0) {
            log.warn("scriptMaxInflight 须为正整数，忽略: {}", transactionDir.resolve(CONFIG_FILE));
            return;
        }
        int applied = group.getMaxInflight();
        int want = Math.max(applied, n);
        if (want != applied) {
            group.setMaxInflight(want);
            log.info("组 '{}' 在途上限 → {}（scriptMaxInflight）", group.name, want);
        }
    }

    /** 子类实现：根据协议创建 Transaction（解析协议特定的路由字段）。 */
    protected abstract Transaction createTransaction(Group group, String txName, Path transactionDir,
                                                      String mainFile, String entry, Integer cmdId,
                                                      String routeKey, Integer port, Map<String, Object> config);

    /** 本协议是否支持声明式 {@code response:}（默认否；HTTP 覆盖为 true）。 */
    protected boolean supportsDeclarativeResponse() {
        return false;
    }

    /**
     * 解析交易级故障注入（M05）：{@code fault:} 节（《12-模拟完备性与多领域扩展方案》）。
     *
     * <p>协议不支持时**显式告警**并忽略——对齐 K10 的教训：配置不静默失效。
     */
    protected void applyFaultConfig(Transaction transaction, Map<String, Object> config, String txName) {
        Object raw = config.get("fault");
        if (raw == null) {
            return;
        }
        if (!supportsFaultInjection()) {
            log.warn("本协议暂不支持 fault: 故障注入（当前支持 HTTP/TCP），忽略: {}/{}", group0(transaction), txName);
            return;
        }
        FaultSpec spec = FaultSpec.fromConfig(raw, group0(transaction) + "/" + txName);
        if (spec != null) {
            transaction.setFaultSpec(spec);
        }
    }

    /** 本协议是否支持交易级故障注入（HTTP/TCP 覆盖为 true；MQ/JOB/PROXY 暂不支持）。 */
    protected boolean supportsFaultInjection() {
        return false;
    }

    // ===== 交易配置键校验（M10，收 K10：拼错键静默无效） =====

    /** 全协议合法键的并集（白名单基集；子类 override 追加协议独有键）。 */
    private static final Set<String> COMMON_KEYS = Set.of(
        "main", "entry",                      // 脚本入口
        "scriptType",                         // 脚本语言（M13：groovy|lua，缺省 groovy）
        "response", "line",                   // 声明式（M09/《05》）
        "fault",                              // 故障注入（M05）
        "scriptMaxInflight",                  // 组级配额（《06》）
        "cmdId", "routeKey", "port",          // 路由键（TCP/HTTP 共用）
        "codec");                             // codec 配置（TCP）

    /** 本协议的合法键集；子类 override 追加（如 HTTP 的 method/path、MQ 的 destination、JOB 的 schedule）。 */
    protected Set<String> allowedConfigKeys() {
        return COMMON_KEYS;
    }

    /**
     * M13：从交易 config 解析脚本语言（{@code scriptType: groovy|lua}）。
     *
     * <p>缺省 groovy（**向后兼容**——存量交易零改动）；未知值**拒绝注册**（注册期报错，
     * 不静默回落——拼错 {@code scriptType: grovy} 会连累交易加载不了，早报早改）。
     */
    protected static String scriptTypeOf(Map<String, Object> config) {
        Object v = config.get("scriptType");
        if (v == null || String.valueOf(v).isBlank()) {
            return "groovy";
        }
        String s = String.valueOf(v).trim().toLowerCase(java.util.Locale.ROOT);
        if (!s.equals("groovy") && !s.equals("lua")) {
            throw new IllegalArgumentException(
                "scriptType 仅支持 groovy|lua（收到: " + v + "）——拼错请改，勿静默回落");
        }
        return s;
    }

    /** 通用键 + 协议独有键的合并（子类 allowedConfigKeys 用）。 */
    protected static Set<String> plus(Set<String> extra) {
        Set<String> all = new java.util.HashSet<>(COMMON_KEYS);
        all.addAll(extra);
        return Set.copyOf(all);
    }

    /**
     * 未知键告警（**含相似建议**）：拼错键的效果会静默丢失（如 scriptMaxInFlight 拼错
     * 大小写后配额不生效），这是 K10 的真痛点——故在注册期对齐一次日志。
     *
     * <p>只 warn 不拒绝注册：未知键可能是未来版本的新键（向后兼容）；
     * 真正致命的拼错（如 main 写错）已有「缺少 main」的报错兜底。
     */
    private void warnUnknownKeys(Map<String, Object> config, String groupName, String txName) {
        Set<String> allowed = allowedConfigKeys();
        List<String> unknown = config.keySet().stream()
            .map(Object::toString)
            .filter(k -> !allowed.contains(k))
            .sorted()
            .toList();
        if (unknown.isEmpty()) {
            return;
        }
        for (String key : unknown) {
            String hint = suggestKey(key, allowed);
            log.warn("交易配置含未知键: {}/{} — \"{}\"{}（合法键: {}）",
                groupName, txName, key,
                hint != null ? "，是否想写 \"" + hint + "\"？" : "（该键的效果不会生效）",
                allowed);
        }
    }

    /** 相似键建议：大小写不敏感相等，或小写编辑距离 ≤2（拼错一个字母/大小写形态的典型场景）。 */
    static String suggestKey(String key, Set<String> allowed) {
        for (String a : allowed) {
            if (a.equalsIgnoreCase(key)) {
                return a;
            }
        }
        String lower = key.toLowerCase(java.util.Locale.ROOT);
        for (String a : allowed) {
            if (levenshtein(lower, a.toLowerCase(java.util.Locale.ROOT)) <= 2) {
                return a;
            }
        }
        return null;
    }

    /** 精简 Levenshtein 编辑距离（两行滚动数组，O(min) 空间）。 */
    static int levenshtein(String a, String b) {
        int n = a.length(), m = b.length();
        if (n == 0) {
            return m;
        }
        if (m == 0) {
            return n;
        }
        int[] prev = new int[m + 1];
        int[] curr = new int[m + 1];
        for (int j = 0; j <= m; j++) {
            prev[j] = j;
        }
        for (int i = 1; i <= n; i++) {
            curr[0] = i;
            for (int j = 1; j <= m; j++) {
                int cost = a.charAt(i - 1) == b.charAt(j - 1) ? 0 : 1;
                curr[j] = Math.min(Math.min(curr[j - 1] + 1, prev[j] + 1), prev[j - 1] + cost);
            }
            int[] tmp = prev;
            prev = curr;
            curr = tmp;
        }
        return prev[m];
    }

    /** 日志用的组名（transaction 为 null 的防御不必要——调用点恒已建组）。 */
    private static String group0(Transaction t) {
        return t.getGroup();
    }

    /** 子类实现：判断是否路由冲突。 */
    protected abstract boolean isRouteConflict(Transaction existing, Transaction newTx);

    /** 子类实现：生成路由描述用于日志。 */
    protected abstract String describeRoute(Transaction tx);

    /**
     * 注册日志用的描述（默认 = {@link #describeRoute}）。
     *
     * <p>与 {@code describeRoute} 分开是因为两者的受众不同：{@code describeRoute} 出现在
     * **路由冲突告警**里，要短（两个交易并排打印）；这个方法只出现在**注册成功**那一条，
     * 可以多带协议专属信息（如代理的拦截入口），让配置在启动时就可见。
     */
    protected String describeRegistration(Transaction tx) {
        return describeRoute(tx);
    }

    // ===== 查询 =====

    /** 按 cmdId 查找交易（TCP 路由用）。 */
    public Transaction findTransactionByCmdId(int cmdId) {
        for (Transaction tx : getAllTransactions()) {
            if (tx.getCmdId() != null && tx.getCmdId() == cmdId) {
                return tx;
            }
        }
        return null;
    }

    /** 按 routeKey / 交易名查找交易——由 TCP 路由索引提供（`TcpGroovyScriptEngine.matchByRouteKey`），
     *  此处不再提供线性遍历版本（原 L-2 的每调用排序已随索引化移除）。 */

    /** 所有交易的快照列表。 */
    public List<Transaction> getAllTransactions() {
        List<Transaction> all = new ArrayList<>();
        for (Group group : groups.values()) {
            all.addAll(group.transactions.values());
        }
        return all;
    }

    /** 所有组的快照列表（观测用）。 */
    public List<Group> allGroups() {
        return new ArrayList<>(groups.values());
    }

    // ===== 端点通知 =====

    /** 汇总各组端口/编解码器配置，通知监听器（如 TcpServerStarter 动态启停端口）。 */
    private void notifyEndpointChange() {
        if (endpointListener == null) {
            return;
        }
        Map<String, GroupEndpoint> endpoints = new HashMap<>();
        for (Group group : groups.values()) {
            // 组内交易的**端口/编解码器**按**名字序**取（确定性）。此前按 ConcurrentHashMap 乱序取「第一个」，
            // 组内多交易且配置不同时会随机决定该端口用哪套 codec（T-2）。
            List<Transaction> txs = new ArrayList<>(group.transactions.values());
            txs.sort(Comparator.comparing(Transaction::getName));
            Integer port = null;
            String codecType = null;
            Map<String, Object> codecConfig = null;
            Set<String> codecSignatures = new LinkedHashSet<>();
            for (Transaction tx : txs) {
                if (port == null) {
                    port = tx.getPort();
                }
                // 只统计**声明了 codec** 的交易——未声明者继承组级 codec，不该制造「不一致」误报
                if (tx.getCodecType() != null) {
                    codecSignatures.add(codecSignature(tx));
                }
                if (codecType == null && tx.getCodecType() != null) {
                    codecType = tx.getCodecType();
                    codecConfig = tx.getCodecConfig();
                }
            }
            if (port == null) {
                continue;
            }
            // 一个端口只解码一次 ⇒ 组内 codec 必须一致；不一致时只有「生效的那个」算数，属**配置误导**，明确告警一次。
            if (codecSignatures.size() > 1 && warnedCodecGroups.add(group.name + "|" + codecSignatures)) {
                log.warn("组 '{}' 内多个交易的编解码器不一致（{}）——端口 {} 只用名字序最小的那个，"
                        + "其余交易的 codec 被忽略；请把 codec 收敛一致，或拆到不同组（见《挡板运行时/02》T-2）",
                    group.name, codecSignatures, port);
            }
            endpoints.put(group.name, new GroupEndpoint(group.name, port, codecType, codecConfig));
        }
        // 仅在端点集**实际变化**时通知（签名含 组名/端口/编解码器类型与配置）——
        // 否则每轮热扫描都会重建端口映射并刷「检测到端点配置变更」日志。
        StringBuilder sig = new StringBuilder();
        endpoints.values().stream()
            .sorted(Comparator.comparing(GroupEndpoint::groupName))
            .forEach(ep -> sig.append(ep.groupName()).append('|').append(ep.port()).append('|')
                .append(ep.codecType()).append('|').append(ep.codecConfig()).append(';'));
        String signature = sig.toString();
        if (signature.equals(lastEndpointSignature)) {
            return;
        }
        // **回调成功后才落签名**：否则监听器抛异常（如某端口绑定失败）时签名已推进，
        // 下轮比判「无变化」直接跳过 → 该端点变更被永久丢弃（端口再也不绑）。
        try {
            endpointListener.onEndpointsChanged(endpoints);
            lastEndpointSignature = signature;
        } catch (Exception e) {
            log.error("端点变更通知失败（不落签名，下轮重试）", e);
        }
    }

    /** 强制重发端点通知（清签名后重算）——手动启停端口后需重新触发端口的建立。 */
    public void forceNotifyEndpoints() {
        lastEndpointSignature = null;
        notifyEndpointChange();
    }

    private static String codecSignature(Transaction tx) {
        return tx.getCodecType() + ":" + tx.getCodecConfig();
    }

    // ===== 配置解析工具 =====

    /** 读取字符串字段并 trim；缺失返回 null。 */
    static String str(Map<String, Object> config, String key) {
        Object val = config.get(key);
        return val != null ? val.toString().trim() : null;
    }

    /** 解析整数字段（数字或字符串）；无效值记警告并返回 null。 */
    static Integer parseInt(Object value, String field) {
        if (value == null) {
            return null;
        }
        try {
            return value instanceof Number n ? n.intValue()
                : Integer.parseInt(value.toString().trim());
        } catch (NumberFormatException e) {
            log.warn("交易配置中 {} 无效: {}", field, value);
            return null;
        }
    }
}

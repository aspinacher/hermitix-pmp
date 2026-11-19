package com.bb_docs.hermitix.mock.server.extensions;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.InputStream;
import java.net.MalformedURLException;
import java.net.URI;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * 扩展 jar 的加载与生命周期：扫目录 → 判变更 → 解压 → 隔离类加载器 → 发现 API。
 *
 * <p>**坏包就地失败、旧 jar 毫发无损**——这条安全语义与交易组 zip 完全同构
 * （{@code AbstractGroovyScriptEngine.processGroupZip}）：先解压到 staging、
 * 通过后才关旧加载器换新的；中途失败由外层 catch 清掉 staging，
 * 旧 jar 仍在 map、加载器未关、继续服务，校验和也不推进（下轮重试）。
 *
 * <p>与交易组的差别只有一处：载荷从 {@code .zip} 换成 {@code .jar}，
 * 加载器从 {@code GroovyClassLoader} 换成 {@code URLClassLoader}
 * （同为 parent-first，实测不可反转，见《01》§6.0）。
 */
public final class ExtensionLoader {

    private static final Logger log = LoggerFactory.getLogger(ExtensionLoader.class);

    /** 一个已上线的扩展。 */
    public static final class Extension {
        public final String name;
        public final ClassLoader classLoader;
        public final Map<String, ExtensionScanner.ExtensionApi> apis;

        Extension(String name, ClassLoader classLoader,
                  Map<String, ExtensionScanner.ExtensionApi> apis) {
            this.name = name;
            this.classLoader = classLoader;
            this.apis = apis;
        }
    }

    private final Path extensionsDir;
    private final Path unpackDir;
    private final Map<String, Extension> loaded = new ConcurrentHashMap<>();
    /**
     * 变更检测：jar -> **上次成功加载**那版内容的 SHA-256。
     *
     * <p>只存内容校验和、不存 mtime：mtime 只能当快速路径，而且 touch / 复制都会让它变
     * （内容没变），终归要落到校验和上。扩展 jar 通常很小，直接算校验和更简单也更准。
     */
    private final Map<Path, String> checksums = new ConcurrentHashMap<>();

    public ExtensionLoader(Path extensionsDir) throws IOException {
        this.extensionsDir = Objects.requireNonNull(extensionsDir, "extensionsDir");
        this.unpackDir = extensionsDir.resolve("unpacked");
        Files.createDirectories(extensionsDir);
        Files.createDirectories(unpackDir);
    }

    /** 扫一遍目录：加载新 jar、重载变更的 jar、卸载已删除的 jar。幂等，可反复调用（热加载）。 */
    public void scanAll() {
        try (var jars = Files.list(extensionsDir)) {
            jars.filter(p -> {
                String n = p.getFileName().toString();
                return n.endsWith(".jar") && !n.startsWith(".");
            }).sorted().forEach(this::processJar);
        } catch (IOException e) {
            log.error("扫描扩展目录失败: {}", extensionsDir, e);
            return;
        }
        removeMissing();
    }

    /**
     * jar -> 已**成功加载**版本的内容校验和（包内可见供测试）。
     *
     * <p>存在的意义是让一条设计承诺可测：**只有加载成功后才记录**。
     * 坏包不记录 ⇒ 下一轮仍判「有变更」并重试；否则坏包会被误判成
     * 「已加载过」而永不重试（旧服务看似活着，实则已无人再管）。
     */
    java.util.Map<Path, String> recordedChecksums() {
        return java.util.Collections.unmodifiableMap(checksums);
    }

    /**
     * 服务发现表：wire 名 -> 该类 API（供 {@link ExtensionDispatcher} 与
     * {@link ExtensionApiDescriptor} 用，即 {@code /__api} 的数据源）。
     *
     * <p>与 {@link #loaded()} 的分工：后者给「要调用」用（带着 classloader），
     * 前者给「要知道有什么」用。两者都随 {@link #scanAll()} 一致更新。
     */
    public Map<String, ExtensionScanner.ExtensionApi> discovery() {
        Map<String, ExtensionScanner.ExtensionApi> out = new HashMap<>();
        loaded.forEach((name, ext) -> ext.apis.forEach(out::put));
        return Map.copyOf(out);
    }

    /**
     * 按**服务名**（Java 类全限定名）找它所属的扩展。
     *
     * <p>{@link #loaded()} 是按 jar 名索引的，而调用方手上只有服务名——
     * 两套键混用会拿到 null（e2e 实测踩过：dispatch 找到了服务、
     * 下一秒 {@code loaded.get(plan.service())} 却是 null，报「服务已卸载」）。
     * 一个 jar 可能含多个可暴露类，所以必须遍历而不是拼个键。
     */
    public Extension extensionOf(String serviceName) {
        for (Extension ext : loaded.values()) {
            if (ext.apis.containsKey(serviceName)) {
                return ext;
            }
        }
        return null;
    }

    /** 当前已上线的扩展（名字 -> Extension）。 */
    public Map<String, Extension> loaded() {
        return Map.copyOf(loaded);
    }

    public void shutdown() {
        loaded.values().forEach(e -> {
            if (e.classLoader instanceof AutoCloseable ac) {
                try {
                    ac.close();
                } catch (Exception ex) {
                    log.warn("关闭扩展 '{}' 的类加载器失败", e.name, ex);
                }
            }
        });
        loaded.clear();
    }

    // ---- 内部 ----

    private void processJar(Path jar) {
        String name = jarName(jar);
        if (name.isEmpty()) {
            log.warn("忽略非法的扩展 jar 名: {}", jar.getFileName());
            return;
        }
        try {
            if (!isJarChanged(jar)) {
                return;
            }

            Path staging = unpackDir.resolve(name + ".staging-" + System.nanoTime());
            Path unpacked = unpackDir.resolve(name);
            try {
                deleteRecursively(staging);
                extractZip(jar, staging);

                // **解压后、建加载器前**发现：只读字节码，不加载类（《01》§3.1）。
                // 发现失败（坏 class / 李鬼替换）⇒ 抛，由下面 catch 走坏包路径，旧 jar 不受影响。
                Map<String, ExtensionScanner.ExtensionApi> apis = discover(staging);

                // 通过后才动旧的：关旧加载器 → 换目录 → put 新扩展（map 中始终有该名字）
                Extension existing = loaded.get(name);
                if (existing != null) {
                    closeQuietly(existing);
                }
                deleteRecursively(unpacked);
                Files.move(staging, unpacked);
                loaded.put(name, new Extension(name,
                    newLoaderFor(unpacked), apis));
                // 校验和**直到这里才推进**：坏包路径不推进，下一轮仍判为「有变更」并重试，
                // 直到有人放一个好 jar 上来。若提前推进，坏包会被误判成「已加载过」而永不重试。
                markLoaded(jar);
                log.info("扩展服务已上线: {}（{} 个方法）", name,
                    apis.values().stream().mapToInt(a -> a.methodInfos().size()).sum());
            } catch (Exception e) {
                deleteRecursively(staging);   // 清掉解压/发现中途的残留；旧 jar 未受影响
                log.error("扩展 '{}' 加载失败（不影响已上线的其它扩展）: {}", name, e.toString());
            }
        } catch (Exception e) {
            log.error("处理扩展 jar '{}' 失败: {}", jar, e.toString());
        }
    }

    /** 遍历解压目录里所有 {@code .class}，逐个交给 {@link ExtensionScanner}。 */
    private Map<String, ExtensionScanner.ExtensionApi> discover(Path root) throws IOException {
        Map<String, ExtensionScanner.ExtensionApi> apis = new HashMap<>();
        try (var walk = Files.walk(root)) {
            for (Path p : walk.filter(Files::isRegularFile)
                .filter(f -> f.getFileName().toString().endsWith(".class"))
                .sorted(Comparator.comparing(Path::toString)).toList()) {
                String entry = root.relativize(p).toString().replace('\\', '/');
                ExtensionScanner.ExtensionApi api = ExtensionScanner.scan(p, entry);
                if (api != null) {
                    ExtensionScanner.ExtensionApi prev = apis.put(api.wireName(), api);
                    if (prev != null) {
                        log.warn("扩展内出现同名类（{}），保留后扫到的那份", api.wireName());
                    }
                }
            }
        }
        if (apis.isEmpty()) {
            throw new IOException("未发现任何可暴露的 public 类");
        }
        return Map.copyOf(apis);
    }

    private void removeMissing() {
        try (var jars = Files.list(extensionsDir)) {
            var names = jars.filter(p -> p.getFileName().toString().endsWith(".jar"))
                .map(ExtensionLoader::jarName).filter(s -> !s.isEmpty()).toList();
            loaded.keySet().removeIf(n -> {
                if (names.contains(n)) {
                    return false;
                }
                Extension gone = loaded.remove(n);
                if (gone != null) {
                    log.info("扩展 jar 已移除，卸载扩展: {}", n);
                    closeQuietly(gone);
                }
                return gone != null;
            });
        } catch (IOException e) {
            log.warn("比对扩展目录失败: {}", extensionsDir, e);
        }
        checksums.keySet().removeIf(p -> !Files.exists(p));
    }

    private static String jarName(Path jar) {
        String n = jar.getFileName().toString();
        if (!n.endsWith(".jar") || n.length() <= ".jar".length()) {
            return "";
        }
        String base = n.substring(0, n.length() - ".jar".length());
        if (base.contains("/") || base.contains("\\") || base.equals(".") || base.equals("..")) {
            return "";
        }
        return base;
    }

    /**
     * 这个 jar 相对上次**成功加载**的版本有没有变。
     *
     * <p>只判、不写：成功加载后才由 {@link #markLoaded} 推进。这样坏包永远判为「有变更」，
     * 下一轮继续重试；也不会出现「校验和已记成坏包的、从此再也不重试」的假稳定。
     */
    private boolean isJarChanged(Path jar) {
        try {
            String sum = computeChecksum(jar);
            return !sum.equals(checksums.get(jar));
        } catch (IOException | RuntimeException e) {
            log.warn("检查扩展 jar 变更失败（当作变更处理，强制重载）: {}", jar, e);
            return true;
        }
    }

    /** 记录「这个 jar 已成功加载成这个版本」——只有成功路径调用。 */
    private void markLoaded(Path jar) {
        try {
            checksums.put(jar, computeChecksum(jar));
        } catch (IOException | RuntimeException e) {
            // 记不上只是下一轮多重载一次（幂等），不影响本次已上线的扩展
            log.warn("记录扩展 jar 校验和失败（下轮会多重载一次）: {}", jar, e);
        }
    }

    private static String computeChecksum(Path file) throws IOException {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            try (InputStream is = Files.newInputStream(file)) {
                byte[] buffer = new byte[8192];
                int read;
                while ((read = is.read(buffer)) > 0) {
                    digest.update(buffer, 0, read);
                }
            }
            return HexFormat.of().formatHex(digest.digest());
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 不可用", e);
        }
    }

    private void closeQuietly(Extension ext) {
        if (ext.classLoader instanceof AutoCloseable ac) {
            try {
                ac.close();
            } catch (Exception e) {
                log.warn("关闭扩展 '{}' 的旧类加载器失败", ext.name, e);
            }
        }
    }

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

    /** 解压 zip 到目标目录（覆盖写入，含 zip-slip 防护；缺少 PK 头明确失败）。 */
    private static void extractZip(Path zipPath, Path destDir) throws IOException {
        try (var head = Files.newInputStream(zipPath)) {
            byte[] magic = new byte[4];
            int n = head.readNBytes(magic, 0, 4);
            if (n < 2 || magic[0] != 'P' || magic[1] != 'K') {
                throw new IOException("不是有效的 jar（缺少 PK 头）: " + zipPath.getFileName());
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
            }
        } catch (IOException e) {
            // 解压失败就地清掉半成品目录；SecurityException 不接，让它直接穿透到坏包路径
            deleteRecursively(destDir);
            throw e;
        }
    }

    /**
     * 每个 jar 一个 URLClassLoader：parent = 平台 CL。
     *
     * <p>parent-first 且不可反转是《01》§6.0 的实测结论（{@code ExtensionClassLoaderTest}），
     * 所以「jar 自带覆盖版依赖」这条路本方案不成立——需要时让业务方自己 shade 改包名。
     */
    private static ClassLoader newLoaderFor(Path unpackedDir) {
        try {
            return new URLClassLoader(new URL[]{unpackedDir.toUri().toURL()},
                ExtensionLoader.class.getClassLoader());
        } catch (MalformedURLException e) {
            throw new IllegalStateException("解压目录 URL 非法: " + unpackedDir, e);
        }
    }
}

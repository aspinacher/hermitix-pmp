package com.bb_docs.hermitix.load.agent;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * 压测脚本 Zip 包：一个文件 = 一个可跑测试。
 *
 * <p>包结构（docs/23 §3）：
 * <pre>
 *   myscript.zip
 *   ├── scenario.yaml     # 测试配置
 *   └── script.lua        # 或 Script.groovy、或 app.jar
 * </pre>
 * `scenario.yaml` 的 {@code script.path} 按 zip 根解析——所以展开后
 * <b>scenario 加载器一行不改</b>，脚本相对路径自然落在展开目录里。
 *
 * <p><b>为什么展开到临时目录而不是直接读 zip 流</b>：加载器、脚本引擎、
 * 数据文件（params 的 .dat）都要按路径访问，让它们全部支持 zip 内路径
 * 等于给每个读文件的地方加一层——而展开只需要一个类，且与 Go 的
 * scriptbuild（编译 Go 方言时也是写到临时目录再加载）同一形态。
 */
public final class Package {

    private Package() {
    }

    /** zip 包的标志扩展名。 */
    private static final String EXT = ".zip";

    /** 包内场景文件的固定名（用户不必猜入口）。 */
    public static final String SCENARIO_FILE = "scenario.yaml";

    /** 是否是一个 Zip 包路径。 */
    public static boolean isPackage(Path p) {
        return p != null && p.getFileName().toString().toLowerCase().endsWith(EXT);
    }

    /**
     * <b>不解压</b>识别包里的脚本模式：按文件后缀。
     *
     * <p>读 zip 的中央目录（{@link java.util.zip.ZipFile} 只读索引，不展开
     * 任何文件）就能列出所有条目名——所以这一步零解压开销，用户拖一个包进来
     * 立刻知道它是什么形态。
     *
     * <p>优先级：jar > groovy > lua（一个包里同时有多个入口文件时，
     * 编译产物优先——它是"已构建"的那个，出现多个说明用户混放了）。
     * @return type（jar/groovy/lua）与对应条目名；识别不出返回 null
     */
    public static Detection detect(Path zip) {
        if (!isPackage(zip)) {
            return null;
        }
        String jar = null, groovy = null, lua = null;
        try (java.util.zip.ZipFile zf = new java.util.zip.ZipFile(zip.toFile())) {
            var en = zf.entries();
            while (en.hasMoreElements()) {
                String n = en.nextElement().getName();
                String lower = n.toLowerCase(java.util.Locale.ROOT);
                if (lower.endsWith(".jar")) {
                    if (jar == null) {
                        jar = n;
                    }
                } else if (lower.endsWith(".groovy")) {
                    if (groovy == null) {
                        groovy = n;
                    }
                } else if (lower.endsWith(".lua")) {
                    if (lua == null) {
                        lua = n;
                    }
                }
            }
        } catch (Exception e) {
            return null; // 读不了 zip:交由 open() 给明确错误
        }
        if (jar != null) {
            return new Detection("jar", jar);
        }
        if (groovy != null) {
            return new Detection("groovy", groovy);
        }
        if (lua != null) {
            return new Detection("lua", lua);
        }
        return null;
    }

    /** 一次识别结果：模式 + 包内条目名。 */
    public record Detection(String type, String entry) {
    }

    /**
     * 打开一个 Zip 包：展开到临时目录。
     *
     * <p>调用方<b>必须</b>关闭返回值（它删掉展开目录）——不收口的后果是
     * 临时目录越攒越多，与 Go 的 scriptbuild {@code defer RemoveAll} 同一条。
     */
    public static Opened open(Path zip) {
        if (!Files.isRegularFile(zip)) {
            throw new IllegalStateException(
                    "脚本包不存在: " + zip.toAbsolutePath());
        }
        Path root;
        try {
            root = Files.createTempDirectory("hermitix-load-pkg-");
        } catch (IOException e) {
            throw new IllegalStateException(
                    "建临时目录失败(脚本包要展开才能跑): " + e.getMessage(), e);
        }

        int entries = 0;
        try (ZipInputStream zin = new ZipInputStream(Files.newInputStream(zip))) {
            ZipEntry e;
            while ((e = zin.getNextEntry()) != null) {
                if (e.isDirectory()) {
                    continue;
                }
                // **防 zip-slip**：条目名里的 ../ 能把文件写到展开目录之外
                // （覆盖系统文件）。规范化路径必须仍在根内——这是解压代码
                // 的必修课，不是可选项。
                Path target = root.resolve(e.getName()).normalize();
                if (!target.startsWith(root)) {
                    throw new IllegalStateException(
                            "脚本包条目越出包根（zip-slip）: " + e.getName());
                }
                Files.createDirectories(target.getParent());
                Files.copy(zin, target);
                zin.closeEntry();
                entries++;
            }
        } catch (Exception ex) {
            // 中途抛错(损坏条目的 IOException / zip-slip 的
            // IllegalStateException)时目录里已有部分文件——不收口就漏
            // 一个半成品临时目录(实测残留过"只剩 scenario.yaml"的壳)。
            removeTree(root);
            throw new IllegalStateException(
                    "展开脚本包失败: " + zip.toAbsolutePath() + " — " + ex.getMessage(), ex);
        }
        if (entries == 0) {
            removeTree(root);
            throw new IllegalStateException(
                    "脚本包是空的(至少要有 " + SCENARIO_FILE + "): " + zip.getFileName());
        }

        Path scenario = root.resolve(SCENARIO_FILE);
        if (!Files.isRegularFile(scenario)) {
            // <b>先列内容再删目录</b>：顺序反了错误信息就是"实有内容: (读不到)"，
            // 而这条信息的全部意义就是告诉用户包里实际有什么。
            String have = list(root);
            removeTree(root);
            throw new IllegalStateException(
                    "脚本包缺少 " + SCENARIO_FILE + "（根目录下）: "
                            + zip.getFileName() + "，实有内容: " + have);
        }
        return new Opened(zip, root, scenario, entries);
    }

    /** 列展开根的直接子项名（错误信息里让用户知道包里实际有什么）。 */
    private static String list(Path root) {
        StringBuilder sb = new StringBuilder();
        try (var ds = Files.newDirectoryStream(root)) {
            for (Path p : ds) {
                if (sb.length() > 0) {
                    sb.append(", ");
                }
                sb.append(p.getFileName());
            }
        } catch (IOException ignored) {
            return "(读不到)";
        }
        return sb.isEmpty() ? "(空)" : sb.toString();
    }

    /**
     * 删树,<b>带重试</b>。
     *
     * <p>为什么不能只删一次:Windows 上刚写完的目录会被杀软/索引器
     * 瞬时占用,单遍删除几乎必漏一两个文件(实测:收口后残留
     * "只剩 scenario.yaml"的壳)。先删文件再删目录,失败等 200ms
     * 重试,三轮后仍不行才放弃(那时是真正被占死,重试也无益)。
     */
    private static void removeTree(Path dir) {
        for (int attempt = 0; attempt < 3; attempt++) {
            if (attempt > 0) {
                try {
                    Thread.sleep(200);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return;
                }
            }
            boolean allDeleted = true;
            try (var s = Files.walk(dir)) {
                for (Path p : s.sorted(java.util.Comparator.reverseOrder())
                        .toList()) {
                    try {
                        if (Files.deleteIfExists(p)) {
                            continue;
                        }
                        allDeleted = false;
                    } catch (IOException e) {
                        allDeleted = false;
                    }
                }
            } catch (IOException e) {
                allDeleted = false;
            }
            if (allDeleted) {
                return;
            }
        }
    }

    /** 一个已展开的包。关闭即删掉展开目录。 */
    public static final class Opened implements AutoCloseable {
        private final Path zip;
        private final Path root;
        private final Path scenario;
        private final int entries;

        private Opened(Path zip, Path root, Path scenario, int entries) {
            this.zip = zip;
            this.root = root;
            this.scenario = scenario;
            this.entries = entries;
        }

        /** 包内场景文件路径（load 它就能跑）。 */
        public Path scenario() {
            return scenario;
        }

        /** 展开根目录（脚本/数据文件都按它解析）。 */
        public Path root() {
            return root;
        }

        public Path zip() {
            return zip;
        }

        public int entries() {
            return entries;
        }

        @Override
        public void close() {
            removeTree(root);
        }
    }

    /** 深一点的验收用：直接展开到指定目录（不经临时目录）。 */
    public static void expandInto(Path zip, Path dest) {
        try (ZipInputStream zin = new ZipInputStream(Files.newInputStream(zip))) {
            ZipEntry e;
            while ((e = zin.getNextEntry()) != null) {
                if (e.isDirectory()) {
                    continue;
                }
                Path target = dest.resolve(e.getName()).normalize();
                if (!target.startsWith(dest)) {
                    throw new IllegalStateException(
                            "脚本包条目越出包根（zip-slip）: " + e.getName());
                }
                Files.createDirectories(target.getParent());
                Files.copy(zin, target);
                zin.closeEntry();
            }
        } catch (IOException ex) {
            throw new IllegalStateException(
                    "展开脚本包失败: " + zip.toAbsolutePath() + " — " + ex.getMessage(), ex);
        }
    }

    /** 打包一个目录成 zip（辅助工具与测试造包用）。 */
    public static void packDir(Path dir, Path zipOut) {
        try (var zos = new java.util.zip.ZipOutputStream(Files.newOutputStream(zipOut))) {
            try (var s = Files.walk(dir)) {
                s.filter(Files::isRegularFile).sorted().forEach(p -> {
                    String rel = dir.relativize(p).toString().replace('\\', '/');
                    try {
                        zos.putNextEntry(new ZipEntry(rel));
                        Files.copy(p, zos);
                        zos.closeEntry();
                    } catch (IOException ex) {
                        throw new RuntimeException("打包失败: " + rel, ex);
                    }
                });
            }
        } catch (IOException | RuntimeException ex) {
            throw new IllegalStateException(
                    "打包目录失败: " + dir + " — " + ex.getMessage(), ex);
        }
    }

    /** 便捷路径构造（相对当前目录）。 */
    public static Path p(String first, String... more) {
        return Paths.get(first, more);
    }
}
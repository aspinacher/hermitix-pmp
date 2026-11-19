package com.bb_docs.hermitix.load.serve;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * 脚本工作台的服务端能力（docs/20 §9.2 的 VuGen 对齐）:
 * **编译**(jar/groovy/lua 三态各自语义)/**打包**(zip 形态从 UI 生成)/**
 * **版本管理**(每次保存前自动快照,可列出/恢复)。
 *
 * <p>版本管理是**本地快照**而非 git——LoadRunner 的脚本版本同样
 * 是产品内建的轻量历史;git 交给用户自己的工程流程。
 */
public final class ScriptOps {

    private static final DateTimeFormatter TS =
            DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss");

    private ScriptOps() {
    }

    // ---- 版本管理 ----

    /**
     * 保存前快照:把当前文件复制到 .versions/ 下(时间戳命名)。
     * 首次保存(文件不存在)不产生版本——没有"上一版"可保。
     */
    public static void snapshot(Path workDir, Path file) {
        if (!Files.isRegularFile(file)) {
            return;
        }
        try {
            Path rel = workDir.toAbsolutePath().relativize(file.toAbsolutePath());
            Path versions = workDir.resolve(".versions").resolve(rel);
            Files.createDirectories(versions);
            String ts = LocalDateTime.now().format(TS);
            Path snap = versions.resolve(ts + "-" + file.getFileName());
            int n = 1;
            while (Files.exists(snap)) { // 同秒多次保存:追加序号
                snap = versions.resolve(ts + "-" + n + "-" + file.getFileName());
                n++;
            }
            Files.copy(file, snap);
        } catch (IOException ignored) {
            // 快照失败不阻塞保存:版本管理是尽力而为的增值能力
        }
    }

    /** 版本列表(新→旧)。 */
    public static List<String> versions(Path workDir, Path file) {
        List<String> out = new ArrayList<>();
        try {
            Path rel = workDir.toAbsolutePath().relativize(file.toAbsolutePath());
            Path versions = workDir.resolve(".versions").resolve(rel);
            if (!Files.isDirectory(versions)) {
                return out;
            }
            try (var ds = Files.list(versions)) {
                ds.sorted(java.util.Comparator.reverseOrder())
                        .forEach(p -> out.add(p.getFileName().toString()));
            }
        } catch (IOException ignored) {
        }
        return out;
    }

    /** 恢复某版本(同样先快照当前——恢复本身可撤销)。 */
    public static void restore(Path workDir, Path file, String version) throws IOException {
        Path rel = workDir.toAbsolutePath().relativize(file.toAbsolutePath());
        Path snap = workDir.resolve(".versions").resolve(rel).resolve(version);
        if (!Files.isRegularFile(snap)) {
            throw new IOException("版本不存在: " + version);
        }
        snapshot(workDir, file); // 恢复前先保住当前
        Files.copy(snap, file, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
    }

    // ---- 编译 ----

    /**
     * 按形态编译:**jar**(javac → jar)/ **groovy**(parseClass 语法检查)/
     * **lua**(luaj 编译检查)。返回 {ok, message, artifact?}。
     *
     * <p>LoadRunner 的"先编译后跑"语义:编译产物/错误直接面向脚本作者,
     * 不等到运行期才暴露语法问题。
     */
    public static Result compile(Path workDir, Path file) {
        String lower = file.getFileName().toString().toLowerCase(java.util.Locale.ROOT);
        try {
            if (lower.endsWith(".java")) {
                return compileJava(workDir, file);
            }
            if (lower.endsWith(".groovy")) {
                return compileGroovy(workDir, file);
            }
            if (lower.endsWith(".lua")) {
                return compileLua(workDir, file);
            }
            return new Result(false, "不认识的脚本形态(支持 .java/.groovy/.lua)", null);
        } catch (Exception e) {
            return new Result(false, e.getMessage() == null ? e.toString() : e.getMessage(), null);
        }
    }

    /** 编译结果。artifact = 编译产物路径(jar 形态才有)。 */
    public record Result(boolean ok, String message, String artifact) {
    }

    /**
     * jar 形态:javac(运行时自带 jdk.compiler——jlink 装包也含)→ jar。
     * 产物与源码同目录:&lt;Name&gt;.jar,清单带 hermitix-script 入口。
     */
    private static Result compileJava(Path workDir, Path file) throws Exception {
        Path srcDir = file.toAbsolutePath().getParent();
        String cls = System.getProperty("java.class.path", "");
        Path out = Files.createTempDirectory("hermitix-load-compile-");
        // javac 经模块方式调用:jlink 运行时没有 javac.exe,但含
        // jdk.compiler 模块——同一命令在完整 JDK 与 jlink 运行时都能用
        String javaBin = Path.of(System.getProperty("java.home"), "bin", "java.exe").toString();
        ProcessBuilder pb = new ProcessBuilder(
                javaBin, "-m", "jdk.compiler/com.sun.tools.javac.Main",
                "-encoding", "UTF-8",
                "-cp", cls,
                "-d", out.toString(),
                file.toAbsolutePath().toString());
        pb.redirectErrorStream(true);
        Process p = pb.start();
        String output = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        int code = p.waitFor();
        if (code != 0) {
            return new Result(false, "javac 失败:\n" + output, null);
        }
        // 找入口类(带 com.bb_docs.hermitix.load.api.Script 实现的主类——从源码里抓
        // "class <Name>")并打 jar:清单与 tools/build 的 java.cmd jar 同约定
        String src = Files.readString(file, StandardCharsets.UTF_8);
        String className = entryClassName(src);
        if (className == null) {
            return new Result(false, "源码里找不到 public class(入口必须是实现 "
                    + "com.bb_docs.hermitix.load.api.Script 的类)", null);
        }
        Path artifact = srcDir.resolve(className + ".jar");
        try (ZipOutputStream zo = new ZipOutputStream(Files.newOutputStream(artifact))) {
            zo.putNextEntry(new ZipEntry("META-INF/MANIFEST.MF"));
            zo.write(("Manifest-Version: 1.0\r\n"
                    + "Main-Class: " + className + "\r\n"
                    + "hermitix-script: " + className + "\r\n").getBytes(StandardCharsets.UTF_8));
            zo.closeEntry();
            Files.walk(out).filter(f -> f.toString().endsWith(".class")).forEach(f -> {
                try {
                    String rel = out.toAbsolutePath().relativize(f.toAbsolutePath()).toString();
                    zo.putNextEntry(new ZipEntry(rel.replace('\\', '/')));
                    zo.write(Files.readAllBytes(f));
                    zo.closeEntry();
                } catch (IOException ignored) {
                }
            });
        }
        return new Result(true, "编译通过 → " + artifact.getFileName()
                + "(入口 " + className + ")", artifact.toAbsolutePath().toString());
    }

    private static String entryClassName(String src) {
        for (String line : src.split("\n")) {
            String t = line.trim();
            if (t.startsWith("public class ") || t.startsWith("class ")) {
                String rest = t.substring(t.indexOf("class ") + 6).trim();
                int sp = rest.indexOf(' ');
                String name = sp > 0 ? rest.substring(0, sp) : rest;
                if (name.endsWith("{")) {
                    name = name.substring(0, name.length() - 1);
                }
                return name.trim();
            }
        }
        return null;
    }

    /** groovy 形态:GroovyClassLoader.parseClass(编译期错误即返回)。 */
    private static Result compileGroovy(Path workDir, Path file) throws Exception {
        groovy.lang.GroovyClassLoader gcl = new groovy.lang.GroovyClassLoader(
                ScriptOps.class.getClassLoader());
        try {
            gcl.parseClass(Files.readString(file, StandardCharsets.UTF_8));
            return new Result(true, "Groovy 编译通过", null);
        } finally {
            try {
                gcl.close();
            } catch (IOException ignored) {
            }
        }
    }

    /** lua 形态:luaj 编译检查(与引擎加载同一条路径)。 */
    private static Result compileLua(Path workDir, Path file) throws Exception {
        org.luaj.vm2.Globals globals = org.luaj.vm2.lib.jse.JsePlatform.standardGlobals();
        globals.load(Files.readString(file, StandardCharsets.UTF_8),
                file.getFileName().toString());
        return new Result(true, "Lua 编译通过", null);
    }

    // ---- 打包 ----

    /**
     * 场景打包成 zip(与 A 期的包形态一致:包根 = scenario.yaml +
     * 脚本 + 数据)。**从桌面 UI 一键生成**,产物落在 out/。
     * 返回包内条目数与产物路径。
     */
    public record PackageResult(int entries, String artifact) {
    }

    public static PackageResult packageScenario(Path workDir, Path scenario) throws IOException {
        // 解析 script.path 与 data 引用:按"场景所在目录"收集
        Path dir = scenario.toAbsolutePath().getParent();
        String raw = Files.readString(scenario, StandardCharsets.UTF_8);
        Path out = Files.createDirectories(workDir.resolve("out"));
        String base = scenario.getFileName().toString().replaceAll("\\.yaml$", "");
        Path artifact = out.resolve(base + ".zip");
        int entries = 0;
        try (ZipOutputStream zo = new ZipOutputStream(Files.newOutputStream(artifact))) {
            // 场景本身
            zo.putNextEntry(new ZipEntry("scenario.yaml"));
            zo.write(raw.getBytes(StandardCharsets.UTF_8));
            zo.closeEntry();
            entries++;
            // 脚本(含同名 .groovy/.lua/.java;jar 形态把 jar 也打进去)
            String scriptPath = scriptPathOf(raw);
            if (scriptPath != null && !scriptPath.isBlank()) {
                Path sp = dir.resolve(scriptPath).normalize();
                if (Files.isRegularFile(sp)) {
                    zo.putNextEntry(new ZipEntry(scriptPath.replace('\\', '/')));
                    zo.write(Files.readAllBytes(sp));
                    zo.closeEntry();
                    entries++;
                }
                // jar 形态:java 源码一并打包(可编译可审计)
                if (scriptPath.toLowerCase(java.util.Locale.ROOT).endsWith(".jar")) {
                    String cls = entryClassNameOfJarSource(dir, scriptPath);
                    if (cls != null) {
                        Path src = dir.resolve(cls + ".java");
                        if (Files.isRegularFile(src)) {
                            zo.putNextEntry(new ZipEntry(cls + ".java"));
                            zo.write(Files.readAllBytes(src));
                            zo.closeEntry();
                            entries++;
                        }
                    }
                }
            }
            // params 引用的本地 .dat(逐个收集,不递归整目录——
            // 避免把无关文件打进包)
            for (String line : raw.split("\n")) {
                String t = line.trim();
                if (t.contains("file:") && t.contains(".dat")) {
                    String v = t.substring(t.indexOf("file:") + 5).trim()
                            .replaceAll("[,}\"\\s]+$", "")
                            .replace("\"", "");
                    Path dp = dir.resolve(v).normalize();
                    if (Files.isRegularFile(dp) && dp.startsWith(dir)) {
                        String zn = dir.toAbsolutePath()
                                .relativize(dp.toAbsolutePath()).toString();
                        zo.putNextEntry(new ZipEntry(zn.replace('\\', '/')));
                        zo.write(Files.readAllBytes(dp));
                        zo.closeEntry();
                        entries++;
                    }
                }
            }
        }
        return new PackageResult(entries, artifact.toAbsolutePath().toString());
    }

    private static String scriptPathOf(String raw) {
        for (String line : raw.split("\n")) {
            String t = line.trim();
            if (t.startsWith("script:") && t.contains("path:")) {
                String v = t.split("path:")[1].trim()
                        .replaceAll("[}\"\\s]+$", "").replace("\"", "");
                if (!v.isEmpty()) {
                    return v;
                }
            }
        }
        return null;
    }

    private static String entryClassNameOfJarSource(Path dir, String jarPath) {
        // 约定:jar 同目录有同名 .java(入口类名 = jar 名)
        String base = filepath_base(jarPath);
        Path src = dir.resolve(base + ".java");
        if (Files.isRegularFile(src)) {
            return base;
        }
        return null;
    }

    private static String filepath_base(String p) {
        int slash = Math.max(p.lastIndexOf('/'), p.lastIndexOf('\\'));
        String name = slash >= 0 ? p.substring(slash + 1) : p;
        return name.endsWith(".jar") ? name.substring(0, name.length() - 4) : name;
    }
}

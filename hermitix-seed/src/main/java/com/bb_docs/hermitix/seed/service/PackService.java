package com.bb_docs.hermitix.seed.service;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;

/**
 * 工作区打包（交付用，见 docs/05 §6）：把脚本 / 字典 / 样例 / 配置打成一个 zip，
 * 并附 `pack-manifest.json`（含每个文件的校验和），便于交付与完整性核对。
 *
 * <p>跳过产出目录与工具/IDE 内部目录；条目按名称排序，保证同样内容得到同样的包序。
 */
public final class PackService {

    /** 打包时跳过的顶层目录。 */
    private static final Set<String> SKIP_DIRS =
            Set.of("output", ".hermitix-seed", "target", ".git", ".idea", ".vscode");

    private static final String MANIFEST_NAME = "pack-manifest.json";

    public record Result(Path archive, int entries, String sha256) {
    }

    public record UnpackReport(boolean ok, Path dir, int extracted, String archiveSha256,
                               List<String> problems) {
        public UnpackReport {
            problems = List.copyOf(problems);
        }
    }

    private PackService() {
    }

    public static Result pack(Path workspace, Path archive) {
        Path base = workspace.toAbsolutePath().normalize();
        Path target = archive.toAbsolutePath().normalize();

        java.util.Set<String> skip = new java.util.LinkedHashSet<>(SKIP_DIRS);
        // 产出根可能被 hermitix-seed.yaml 改过名（如 outputRoot: out），要按配置排除
        Path outputRoot = base.resolve(WorkspaceConfig.load(base).outputRoot()).normalize();
        if (outputRoot.startsWith(base) && outputRoot.getNameCount() > base.getNameCount()) {
            skip.add(base.relativize(outputRoot).getName(0).toString());
        }

        List<Path> files = collect(base, target, skip);

        try {
            Path parent = target.getParent();
            if (parent != null) {
                Files.createDirectories(parent);
            }
            try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(target))) {
                List<Map<String, Object>> entries = new ArrayList<>();
                for (Path file : files) {
                    String name = base.relativize(file).toString().replace('\\', '/');
                    zip.putNextEntry(new ZipEntry(name));
                    zip.write(Files.readAllBytes(file));
                    zip.closeEntry();

                    Map<String, Object> entry = new LinkedHashMap<>();
                    entry.put("name", name);
                    entry.put("bytes", Files.size(file));
                    entry.put("sha256", Checksums.sha256(file));
                    entries.add(entry);
                }
                zip.putNextEntry(new ZipEntry(MANIFEST_NAME));
                zip.write(manifestJson(entries).getBytes(StandardCharsets.UTF_8));
                zip.closeEntry();
            }
        } catch (IOException e) {
            throw new UncheckedIOException("打包失败：" + target, e);
        }
        return new Result(target, files.size(), Checksums.sha256(target));
    }

    /** 收集要打包的文件：跳过产出/内部目录、跳过包自身，按相对名排序。 */
    private static List<Path> collect(Path base, Path archive, Set<String> skipDirs) {
        List<Path> files = new ArrayList<>();
        try (Stream<Path> walk = Files.walk(base)) {
            for (Path path : walk.filter(Files::isRegularFile).toList()) {
                Path normalized = path.toAbsolutePath().normalize();
                if (normalized.equals(archive)) {
                    continue;
                }
                Path relative = base.relativize(normalized);
                if (relative.getNameCount() > 1 && skipDirs.contains(relative.getName(0).toString())) {
                    continue;
                }
                files.add(normalized);
            }
        } catch (IOException e) {
            throw new UncheckedIOException("无法遍历工作区：" + base, e);
        }
        files.sort((a, b) -> base.relativize(a).toString().compareTo(base.relativize(b).toString()));
        return files;
    }

    /**
     * 解包并**按清单校验**（见 docs/05 §6）：逐条核对 sha256，并阻止 zip-slip
     * （条目名不得越出目标目录）。
     *
     * <p>回报里带**包自身的 sha256**。这一步不能省：包内那份清单和产物一样
     * 是可改的——把内容换掉、同时把清单里对应的 sha256 也改掉，
     * 逐条校验会全数通过（实测如此）。唯一能拦住它的是收方拿这个值
     * 去和 {@code pack} 当时报的值对，所以 unpack 必须把它报出来，
     * 而不是只丢下一句"校验通过"。
     */
    public static UnpackReport unpack(Path archive, Path targetDir) {
        Path base = targetDir.toAbsolutePath().normalize();
        List<String> problems = new ArrayList<>();
        Map<String, String> expected = new LinkedHashMap<>();
        int extracted = 0;

        try (ZipFile zip = new ZipFile(archive.toFile())) {
            ZipEntry manifest = zip.getEntry(MANIFEST_NAME);
            if (manifest == null) {
                problems.add("包内缺少 " + MANIFEST_NAME + "，无法校验完整性");
            } else {
                expected.putAll(readExpected(new String(
                        zip.getInputStream(manifest).readAllBytes(), StandardCharsets.UTF_8)));
            }

            Files.createDirectories(base);
            Enumeration<? extends ZipEntry> entries = zip.entries();
            while (entries.hasMoreElements()) {
                ZipEntry entry = entries.nextElement();
                if (entry.isDirectory() || MANIFEST_NAME.equals(entry.getName())) {
                    continue;
                }
                Path target = base.resolve(entry.getName()).normalize();
                if (!target.startsWith(base)) {
                    problems.add("条目越出目标目录（疑似 zip-slip）：" + entry.getName());
                    continue;
                }
                Path parent = target.getParent();
                if (parent != null) {
                    Files.createDirectories(parent);
                }
                try (InputStream in = zip.getInputStream(entry)) {
                    Files.copy(in, target, StandardCopyOption.REPLACE_EXISTING);
                }
                extracted++;

                String want = expected.get(entry.getName());
                if (want == null) {
                    problems.add("清单里没有该条目：" + entry.getName());
                } else if (!want.equalsIgnoreCase(Checksums.sha256(target))) {
                    problems.add("校验和不符：" + entry.getName());
                }
            }

            for (String name : expected.keySet()) {
                if (zip.getEntry(name) == null) {
                    problems.add("清单里有、但包内缺失：" + name);
                }
            }
        } catch (IOException e) {
            throw new UncheckedIOException("解包失败：" + archive, e);
        }
        // 包自身的校验和也报出来：包内清单是**可以被一起伪造**的
        // （内容改掉、清单里的 sha256 同步改掉，逐条校验就全过了），
        // 唯一拦住它的是收方拿本值去和 `pack` 当时报的值对。
        // 只打印"校验通过"而不给这个值，等于把该做的核对留给用户自己想办法。
        return new UnpackReport(problems.isEmpty(), base, extracted,
                Checksums.sha256(archive), problems);
    }

    /** 读 pack-manifest.json 里的「条目名 → sha256」（JSON 是 YAML 子集）。 */
    private static Map<String, String> readExpected(String text) {
        Map<String, String> out = new LinkedHashMap<>();
        Object loaded = new org.yaml.snakeyaml.Yaml().load(text);
        if (loaded instanceof Map<?, ?> map && map.get("files") instanceof List<?> list) {
            for (Object item : list) {
                if (item instanceof Map<?, ?> file && file.get("name") != null) {
                    out.put(String.valueOf(file.get("name")), String.valueOf(file.get("sha256")));
                }
            }
        }
        return out;
    }

    private static String manifestJson(List<Map<String, Object>> entries) {
        StringBuilder sb = new StringBuilder();
        sb.append("{\n");
        sb.append("  \"packedAt\": \"").append(LocalDateTime.now()).append("\",\n");
        sb.append("  \"files\": [\n");
        for (int i = 0; i < entries.size(); i++) {
            Map<String, Object> entry = entries.get(i);
            sb.append("    {\"name\": \"").append(entry.get("name")).append("\", ")
                    .append("\"bytes\": ").append(entry.get("bytes")).append(", ")
                    .append("\"sha256\": \"").append(entry.get("sha256")).append("\"}")
                    .append(i < entries.size() - 1 ? "," : "").append("\n");
        }
        sb.append("  ]\n}\n");
        return sb.toString();
    }
}

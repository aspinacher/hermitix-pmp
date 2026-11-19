package com.bb_docs.hermitix.load.serve;

import com.bb_docs.hermitix.load.json.Json;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 跨项目复制场景（多项目定位的实际用法：新项目往往从旧项目"复制一份
 * 改改参数"，而不是从零写）。
 *
 * <p>复制内容：场景 yaml + 它引用的脚本 + params 引用的 .dat
 * （即"能跑起来"所需的最小闭包）。目标项目内按需改写相对路径
 * （场景在 scenarios/ 下、脚本若在 scripts/ 下）。
 */
public final class ProjectCopy {

    private ProjectCopy() {
    }

    /**
     * 从源项目复制场景到目标项目。
     *
     * @param srcRoot 源项目根
     * @param dstRoot 目标项目根
     * @param name    场景文件名(如 a.yaml)
     * @return 复制清单(相对目标项目的路径)
     */
    public static List<String> copyScenario(Path srcRoot, Path dstRoot, String name)
            throws IOException {
        List<String> copied = new ArrayList<>();
        Path srcScen = srcRoot.resolve("scenarios").resolve(name).normalize();
        if (!srcScen.startsWith(srcRoot.resolve("scenarios")) || !Files.isRegularFile(srcScen)) {
            throw new IOException("源场景不存在: " + name);
        }
        String raw = Files.readString(srcScen, StandardCharsets.UTF_8);
        Path dstScenDir = dstRoot.resolve("scenarios");
        Files.createDirectories(dstScenDir);
        Path dstScen = dstScenDir.resolve(name);
        Files.writeString(dstScen, raw, StandardCharsets.UTF_8);
        copied.add("scenarios/" + name);

        // 脚本:从场景里抓 script.path
        String scriptPath = scriptPathOf(raw);
        if (scriptPath != null && !scriptPath.isBlank()) {
            Path srcScript = resolveIn(srcRoot, scriptPath);
            if (srcScript != null && Files.isRegularFile(srcScript)) {
                // 目标项目里放到 scripts/ 下(与 workspace 布局一致)
                String base = Path.of(scriptPath).getFileName().toString();
                Path dstScript = dstRoot.resolve("scripts").resolve(base);
                Files.createDirectories(dstScript.getParent());
                Files.copy(srcScript, dstScript, StandardCopyOption.REPLACE_EXISTING);
                copied.add("scripts/" + base);
                // 场景里的 path 改成目标项目内的相对路径
                String newRaw = raw.replace(scriptPath, "scripts/" + base);
                Files.writeString(dstScen, newRaw, StandardCharsets.UTF_8);
            }
        }

        // 参数文件(.dat):逐个复制
        for (String dat : dataFilesOf(raw)) {
            Path srcDat = resolveIn(srcRoot, dat);
            if (srcDat != null && Files.isRegularFile(srcDat)) {
                String base = Path.of(dat).getFileName().toString();
                Path dstDat = dstRoot.resolve("scripts").resolve(base);
                Files.createDirectories(dstDat.getParent());
                Files.copy(srcDat, dstDat, StandardCopyOption.REPLACE_EXISTING);
                copied.add("scripts/" + base);
                String newRaw = Files.readString(dstScen, StandardCharsets.UTF_8)
                        .replace(dat, "scripts/" + base);
                Files.writeString(dstScen, newRaw, StandardCharsets.UTF_8);
            }
        }
        return copied;
    }

    /** 场景里的 script.path。 */
    private static String scriptPathOf(String raw) {
        for (String line : raw.split("\n")) {
            String t = line.trim();
            if (t.startsWith("script:") && t.contains("path:")) {
                // **按逗号截断**:flow 风格是 {type: go, path: demo.jar, name: X}
                // ——只去尾部标点会得到 "demo.jar, name: X"(实测 500:
                // Illegal char)
                String v = t.split("path:")[1].trim();
                int comma = v.indexOf(',');
                if (comma >= 0) {
                    v = v.substring(0, comma);
                }
                v = v.trim().replaceAll("[}\\s]+$", "").replace("\"", "");
                if (!v.isEmpty()) {
                    return v;
                }
            }
        }
        return null;
    }

    /** 场景里 params 引用的 .dat 文件。 */
    private static List<String> dataFilesOf(String raw) {
        List<String> out = new ArrayList<>();
        for (String line : raw.split("\n")) {
            String t = line.trim();
            if (t.contains("file:") && t.contains(".dat")) {
                String v = t.substring(t.indexOf("file:") + 5).trim()
                        .replaceAll("[,}\\s]+$", "").replace("\"", "");
                if (!v.isEmpty()) {
                    out.add(v);
                }
            }
        }
        return out;
    }

    /** 在项目根内解析相对路径(越界返回 null)。 */
    private static Path resolveIn(Path root, String rel) {
        Path p = root.resolve(rel).normalize();
        return p.startsWith(root) ? p : null;
    }
}

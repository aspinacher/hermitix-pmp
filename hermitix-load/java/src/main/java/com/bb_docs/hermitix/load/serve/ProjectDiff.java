package com.bb_docs.hermitix.load.serve;

import com.bb_docs.hermitix.load.json.Json;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;

/**
 * 项目对比（多项目定位的实际需求）。
 *
 * <p><b>为什么需要</b>：多项目并行时，"这两个项目的压测参数差在哪"
 * 是高频问题——复制场景后改了参数，改了什么？靠人 diff 文件不现实。
 * 这里给出**结构化差异**：场景清单差异 + 同一场景的参数段差异。
 */
public final class ProjectDiff {

    private ProjectDiff() {
    }

    /**
     * 对比两个项目。
     *
     * @return {onlyInA, onlyInB, common:[{name, sections:{seg: 差异描述}}]}
     */
    public static Map<String, Object> compare(Path rootA, Path rootB)
            throws IOException {
        Map<String, String> a = scenes(rootA);
        Map<String, String> b = scenes(rootB);
        List<String> onlyA = new ArrayList<>();
        List<String> onlyB = new ArrayList<>();
        List<String> common = new ArrayList<>();
        for (String k : a.keySet()) {
            if (b.containsKey(k)) {
                common.add(k);
            } else {
                onlyA.add(k);
            }
        }
        for (String k : b.keySet()) {
            if (!a.containsKey(k)) {
                onlyB.add(k);
            }
        }
        List<Map<String, Object>> diffs = new ArrayList<>();
        for (String name : common) {
            Map<String, Object> segs = new LinkedHashMap<>();
            for (String sec : new String[]{"pool", "throttle", "rampup", "run", "sla"}) {
                String sa = sectionOf(a.get(name), sec);
                String sb = sectionOf(b.get(name), sec);
                if (sa.isBlank() && sb.isBlank()) {
                    continue;
                }
                if (!sa.equals(sb)) {
                    Map<String, Object> d = new LinkedHashMap<>();
                    d.put("a", sa);
                    d.put("b", sb);
                    segs.put(sec, d);
                }
            }
            if (!segs.isEmpty()) {
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("name", name);
                m.put("sections", segs);
                diffs.add(m);
            }
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("onlyInA", onlyA);
        out.put("onlyInB", onlyB);
        out.put("diffs", diffs);
        return out;
    }

    /** 读项目里所有场景(文件名 → 内容)。 */
    private static Map<String, String> scenes(Path root) throws IOException {
        Map<String, String> out = new LinkedHashMap<>();
        Path dir = root.resolve("scenarios");
        if (!Files.isDirectory(dir)) {
            return out;
        }
        try (var ds = Files.list(dir)) {
            for (Path p : ds.filter(Files::isRegularFile).toList()) {
                out.put(p.getFileName().toString(),
                        Files.readString(p, StandardCharsets.UTF_8));
            }
        }
        return out;
    }

    /** 取场景里某段(flow 一行 / 块多行)。 */
    private static String sectionOf(String raw, String section) {
        if (raw == null) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        boolean inBlock = false;
        for (String line : raw.split("\n")) {
            String t = line.strip();
            if (!inBlock && t.startsWith(section + ":")) {
                if (t.contains("{")) {
                    sb.append(t).append('\n');
                } else {
                    inBlock = true;
                    sb.append(t).append('\n');
                }
                continue;
            }
            if (inBlock) {
                if (!line.isEmpty() && !line.startsWith(" ") && !line.startsWith("\t")) {
                    inBlock = false;
                    continue;
                }
                sb.append(line).append('\n');
            }
        }
        return sb.toString().strip();
    }
}

package com.bb_docs.hermitix.load.serve;

import com.bb_docs.hermitix.load.json.Json;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 项目模板（多项目的配置复用）。
 *
 * <p><b>为什么需要</b>：多项目场景下，每个项目都要填一遍用户数/线程/
 * 流控/启动曲线/时长——这些参数往往**因项目而异**（压测目标不同），
 * 但流控模式、线程配比、启动曲线这些**骨架**常常一致。与其复制粘贴
 * 整个场景，不如抽出一份"参数骨架"复用。
 *
 * <p>模板是纯参数（不含场景内容），落盘在项目目录的
 * {@code .template.json}，可跨项目复制。
 */
public final class ProjectTemplate {

    /** 模板文件名(项目目录内)。 */
    public static final String FILE = ".template.json";

    private ProjectTemplate() {
    }

    /**
     * 从项目的场景里抽出参数骨架(取第一个场景的 pool/throttle/rampup/run)。
     */
    public static Map<String, Object> extract(Path projectRoot) throws IOException {
        Map<String, Object> tpl = new LinkedHashMap<>();
        Path scenDir = projectRoot.resolve("scenarios");
        if (!Files.isDirectory(scenDir)) {
            return tpl;
        }
        try (var ds = Files.list(scenDir)) {
            var first = ds.filter(Files::isRegularFile).findFirst();
            if (first.isEmpty()) {
                return tpl;
            }
            String raw = Files.readString(first.get(), StandardCharsets.UTF_8);
            tpl.put("pool", sectionText(raw, "pool"));
            tpl.put("throttle", sectionText(raw, "throttle"));
            tpl.put("rampup", sectionText(raw, "rampup"));
            tpl.put("run", sectionText(raw, "run"));
            tpl.put("source", first.get().getFileName().toString());
        }
        return tpl;
    }

    /** 取出某个顶层段(flow 风格整行,或块风格多行)。 */
    private static String sectionText(String raw, String section) {
        StringBuilder sb = new StringBuilder();
        boolean inBlock = false;
        for (String line : raw.split("\n")) {
            String t = line.strip();
            if (t.startsWith(section + ":")) {
                if (t.contains("{")) {
                    // flow 风格:一行
                    sb.append(t).append('\n');
                } else {
                    inBlock = true;
                    sb.append(t).append('\n');
                }
                continue;
            }
            if (inBlock) {
                // 块风格:后续缩进行
                if (!line.isEmpty() && !line.startsWith(" ") && !line.startsWith("\t")) {
                    break;
                }
                sb.append(line).append('\n');
                inBlock = false;
            }
        }
        return sb.toString().strip();
    }

    /** 保存模板到项目。 */
    public static void save(Path projectRoot, Map<String, Object> tpl)
            throws IOException {
        Path p = projectRoot.resolve(FILE);
        Files.writeString(p, Json.write(tpl), StandardCharsets.UTF_8);
    }

    /** 读取模板(不存在返回空)。 */
    public static Map<String, Object> load(Path projectRoot) throws IOException {
        Path p = projectRoot.resolve(FILE);
        if (!Files.isRegularFile(p)) {
            return new LinkedHashMap<>();
        }
        return Json.parseObject(Files.readString(p, StandardCharsets.UTF_8));
    }

    /**
     * 把模板套到目标项目：替换目标项目里所有场景的对应段。
     * （场景的结构不变——脚本/参数化不动，只换压测参数骨架）
     */
    public static int apply(Path projectRoot, Map<String, Object> tpl)
            throws IOException {
        Path scenDir = projectRoot.resolve("scenarios");
        if (!Files.isDirectory(scenDir)) {
            return 0;
        }
        int n = 0;
        try (var ds = Files.list(scenDir)) {
            for (Path p : ds.filter(Files::isRegularFile).toList()) {
                String raw = Files.readString(p, StandardCharsets.UTF_8);
                String out = raw;
                for (String sec : new String[]{"pool", "throttle", "rampup", "run"}) {
                    Object v = tpl.get(sec);
                    if (v == null) {
                        continue;
                    }
                    String text = String.valueOf(v);
                    if (text.isBlank()) {
                        continue;
                    }
                    out = replaceSection(out, sec, text);
                }
                if (!out.equals(raw)) {
                    Files.writeString(p, out, StandardCharsets.UTF_8);
                    n++;
                }
            }
        }
        return n;
    }

    /** 替换场景里某个顶层段(flow 一行 / 块多行)。 */
    private static String replaceSection(String raw, String section, String newText) {
        String[] lines = raw.split("\n", -1);
        StringBuilder sb = new StringBuilder();
        boolean inBlock = false;
        for (String line : lines) {
            String t = line.strip();
            if (!inBlock && t.startsWith(section + ":")) {
                sb.append(newText).append('\n');
                if (!t.contains("{")) {
                    inBlock = true; // 块风格:跳过原块内容
                }
                continue;
            }
            if (inBlock) {
                if (!line.isEmpty() && !line.startsWith(" ") && !line.startsWith("\t")) {
                    inBlock = false;
                    sb.append(line).append('\n');
                }
                continue; // 丢弃原块内容
            }
            sb.append(line).append('\n');
        }
        return sb.toString();
    }
}

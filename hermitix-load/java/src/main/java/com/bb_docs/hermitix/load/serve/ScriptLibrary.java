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

/**
 * 脚本库（项目内 scripts/ 目录的独立管理）。
 *
 * <p><b>为什么需要</b>：脚本此前只能"依附场景"存在——打开场景才知道
 * 它的脚本路径。但真实项目里有一批**公共脚本**（登录、签名、造数），
 * 多个场景复用；它们该有自己的位置与列表，而不是每个场景各写一份。
 *
 * <p>脚本库与场景的关系：场景仍可通过 {@code script.path} 引用库里的
 * 脚本（相对项目根，如 {@code scripts/login.lua}）。
 */
public final class ScriptLibrary {

    /** 支持的脚本后缀(与引擎的三形态一致)。 */
    private static final String[] EXTS = {".lua", ".groovy", ".java"};

    private ScriptLibrary() {
    }

    /** 列出项目脚本库里的脚本。 */
    public static List<Map<String, Object>> list(Path projectRoot) {
        List<Map<String, Object>> out = new ArrayList<>();
        Path dir = projectRoot.resolve("scripts");
        if (!Files.isDirectory(dir)) {
            return out;
        }
        try (var ds = Files.list(dir)) {
            ds.filter(Files::isRegularFile)
                    .filter(p -> {
                        String n = p.getFileName().toString().toLowerCase(java.util.Locale.ROOT);
                        for (String e : EXTS) {
                            if (n.endsWith(e)) {
                                return true;
                            }
                        }
                        return false;
                    })
                    .sorted((a, b) -> a.getFileName().toString()
                            .compareTo(b.getFileName().toString()))
                    .forEach(p -> {
                        Map<String, Object> m = new LinkedHashMap<>();
                        m.put("file", "scripts/" + p.getFileName());
                        m.put("name", p.getFileName().toString());
                        m.put("size", p.toFile().length());
                        out.add(m);
                    });
        } catch (IOException ignored) {
        }
        return out;
    }

    /** 新建脚本(空模板或指定内容)。 */
    public static Map<String, Object> create(Path projectRoot, String name,
                                             String content) throws IOException {
        if (name == null || name.isBlank()) {
            throw new IllegalArgumentException("脚本名不能为空");
        }
        String fileName = name.trim();
        if (!fileName.contains(".")) {
            fileName += ".lua";
        }
        String lower = fileName.toLowerCase(java.util.Locale.ROOT);
        boolean ok = false;
        for (String e : EXTS) {
            if (lower.endsWith(e)) {
                ok = true;
                break;
            }
        }
        if (!ok) {
            throw new IllegalArgumentException("只支持 .lua/.groovy/.java");
        }
        Path dir = projectRoot.resolve("scripts");
        Files.createDirectories(dir);
        Path p = dir.resolve(fileName).normalize();
        if (!p.startsWith(dir)) {
            throw new IllegalArgumentException("脚本名非法: " + name);
        }
        if (Files.exists(p)) {
            throw new IOException("脚本已存在: " + fileName);
        }
        String body = content != null && !content.isBlank()
                ? content
                : templateFor(lower);
        Files.writeString(p, body, StandardCharsets.UTF_8);
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("file", "scripts/" + fileName);
        m.put("created", true);
        return m;
    }

    /** 删除脚本。 */
    public static void delete(Path projectRoot, String rel) throws IOException {
        if (rel == null || rel.isBlank()) {
            throw new IllegalArgumentException("缺少 file");
        }
        Path dir = projectRoot.resolve("scripts").normalize();
        // rel 形如 scripts/login.lua——**已含 scripts/ 前缀**,再拼一次
        // 会变成 scripts/scripts/login.lua(实测 500)
        Path p = projectRoot.resolve(rel).normalize();
        if (!p.startsWith(dir)) {
            throw new IllegalArgumentException("路径越出脚本库");
        }
        if (!Files.exists(p)) {
            throw new IOException("脚本不存在: " + rel);
        }
        Files.delete(p);
    }

    /** 按形态给默认模板。 */
    private static String templateFor(String lower) {
        if (lower.endsWith(".lua")) {
            return "-- 新脚本\nfunction init(api, ctx) end\n\n"
                    + "function action(api, ctx, iteration) end\n\n"
                    + "function end_(api, ctx) end\n";
        }
        if (lower.endsWith(".groovy")) {
            return "import com.bb_docs.hermitix.load.api.Api\nimport com.bb_docs.hermitix.load.api.Context\n\n"
                    + "class Demo implements com.bb_docs.hermitix.load.api.Script {\n"
                    + "    void init(Context ctx, Api api) {}\n"
                    + "    void action(Context ctx, Api api, int iteration) {}\n"
                    + "    void end(Context ctx, Api api) {}\n"
                    + "}\n";
        }
        return "import com.bb_docs.hermitix.load.api.Api;\nimport com.bb_docs.hermitix.load.api.Context;\n\n"
                + "public class Demo implements com.bb_docs.hermitix.load.api.Script {\n"
                + "    public void init(Context ctx, Api api) {}\n"
                + "    public void action(Context ctx, Api api, int iteration) {}\n"
                + "    public void end(Context ctx, Api api) {}\n"
                + "}\n";
    }
}

package com.bb_docs.hermitix.seed.service;

import org.yaml.snakeyaml.Yaml;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 读取运行清单 manifest.json（JSON 是 YAML 子集，用 SnakeYAML 解析）。 */
public final class ManifestReader {

    public record Entry(String name, long bytes, String sha256) {
    }

    public record Data(String runId, String batch, String script, long seed,
                       Map<String, String> params, List<Entry> entries, String generatedAt) {
        public Data {
            params = Map.copyOf(params);
            entries = List.copyOf(entries);
        }
    }

    private ManifestReader() {
    }

    public static Data read(Path manifestJson) {
        String text;
        try {
            text = Files.readString(manifestJson, StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException("无法读取运行清单：" + manifestJson, e);
        }
        Object loaded = new Yaml().load(text);
        if (!(loaded instanceof Map<?, ?> m)) {
            throw new IllegalArgumentException("运行清单格式不正确：" + manifestJson);
        }
        return new Data(str(m.get("runId")), str(m.get("batch")), str(m.get("script")),
                num("运行清单的 seed", m.get("seed")), params(m.get("params")), entries(m.get("files")),
                str(m.get("generatedAt")));
    }

    private static Map<String, String> params(Object o) {
        Map<String, String> out = new LinkedHashMap<>();
        if (o instanceof Map<?, ?> m) {
            for (Map.Entry<?, ?> e : m.entrySet()) {
                out.put(str(e.getKey()), str(e.getValue()));
            }
        }
        return out;
    }

    /**
     * 读文件条目列表；结构不对就**明确报错**，不静默跳过。
     *
     * <p>早先是「不是 Map 就跳过、字段缺了就填 null/0」。那让一份被改坏或被截断的清单
     * 读起来像「就这么几个文件」——核验于是报「核验通过」而实际漏掉了大半个批次。
     * 清单是**外部输入**（要和产物一起被拷走、也可能被改），必须按不可信数据处理。
     */
    private static List<Entry> entries(Object o) {
        if (o == null) {
            throw new IllegalArgumentException("运行清单缺少 files 字段，无法核验");
        }
        if (!(o instanceof List<?> items)) {
            throw new IllegalArgumentException("运行清单的 files 必须是列表，当前为 "
                    + o.getClass().getSimpleName());
        }
        List<Entry> list = new ArrayList<>(items.size());
        for (int i = 0; i < items.size(); i++) {
            Object item = items.get(i);
            if (!(item instanceof Map<?, ?> m)) {
                throw new IllegalArgumentException("运行清单第 " + (i + 1)
                        + " 个文件条目不是对象（当前为 "
                        + (item == null ? "null" : item.getClass().getSimpleName()) + "）");
            }
            String name = str(m.get("name"));
            if (name == null || name.isBlank()) {
                throw new IllegalArgumentException("运行清单第 " + (i + 1) + " 个文件条目缺少 name");
            }
            String sha256 = str(m.get("sha256"));
            if (sha256 == null || sha256.isBlank()) {
                throw new IllegalArgumentException("文件条目 " + name + " 缺少 sha256，无法核验");
            }
            list.add(new Entry(name, num("文件条目 " + name, m.get("bytes")), sha256));
        }
        return list;
    }

    private static String str(Object v) {
        return v == null ? null : String.valueOf(v);
    }

    /** 读数值字段；解析失败时报出**是哪个字段**，而不是裸的 NumberFormatException。 */
    private static long num(String what, Object v) {
        if (v == null) {
            return 0;
        }
        if (v instanceof Number n) {
            return n.longValue();
        }
        try {
            return Long.parseLong(String.valueOf(v).trim());
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException(what + " 不是整数：" + v);
        }
    }
}

package com.bb_docs.hermitix.seed.service.exec;

import com.bb_docs.hermitix.seed.spi.model.DictDef;
import com.bb_docs.hermitix.seed.spi.model.EntityDef;
import com.bb_docs.hermitix.seed.spi.model.FieldDef;
import com.bb_docs.hermitix.seed.spi.model.OutputDef;
import com.bb_docs.hermitix.seed.spi.model.ScriptDef;
import org.yaml.snakeyaml.Yaml;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * {@link Task} / {@link TaskResult} 的 JSON 编解码（见 docs/30 §6）。
 *
 * <p><b>编码用 {@code web/Json}，解码仍用 SnakeYAML</b>。早先两端都用
 * {@code new Yaml().dump(...)}，理由是「SnakeYAML 是 JSON 超集」——这话只对了一半：
 * 超集指的是**读**（YAML 解析器吃得下 JSON），而 SnakeYAML <b>dump 出来的是 YAML，
 * 不是 JSON</b>。实测执行节点响应：
 * <pre>{artifact: 'C:\x.csv', rows: 2, sha256: b47...}</pre>
 * ——键不加引号、字符串用单引号。而 {@code HttpExecutor} 与
 * {@code ExecNodeServer} 都声明 {@code Content-Type: application/json}，
 * 于是任何标准 JSON 客户端（jq / JS / Python / Go）拿到手就解析失败：
 * 一个**声明了 JSON 却没发 JSON**的线上协议。
 *
 * <p>留 SnakeYAML 做解码是故意的：它吃得下 JSON，且控制节点可能就是别的
 * 语言写的——那边的库一定吐标准 JSON。方向不对称但各自正确：
 * <b>发标准 JSON，收宽松 YAML</b>。
 *
 * <p><b>为什么手写映射而不靠 YAML 直接反序列化成 record</b>：
 * {@link FieldDef#params()} 是 {@code Map<String,Object>}，其值来自脚本/YAML，
 * 可能是 Integer / Double / Boolean / List / 嵌套 Map。让 YAML 自己定型
 * 在跨进程时会把 {@code 5} 与 {@code 5.0} 弄混，进而让 {@code min: 5} 与
 * {@code min: 5.0} 行为不同。这里只传**原样结构**，由内核按既有
 * {@code Options.integer/dbl} 的口径定型，和控制节点本地跑完全一致。
 */
final class TaskJson {

    private TaskJson() {
    }

    static String toJson(Task task) {
        Map<String, Object> root = new LinkedHashMap<>();
        root.put("script", script(task.script()));
        root.put("entity", task.entity());
        root.put("rowStart", task.rowStart());
        root.put("rowEnd", task.rowEnd());
        root.put("seed", task.seed());
        root.put("params", new LinkedHashMap<>(task.params()));   // 本就是 Map<String,String>
        root.put("output", output(task.output()));
        root.put("target", task.target().toString());
        root.put("shards", task.shards());
        // 字典等相对路径的解析基准必须随任务一起过网：远程节点的 CWD 与控制节点
        // 毫无关系，少了它，执行节点只会在自己的当前目录下找字典文件。
        if (task.dictBase() != null) {
            root.put("dictBase", task.dictBase().toString());
        }
        if (task.dictEncoding() != null) {
            root.put("dictEncoding", task.dictEncoding());
        }
        return com.bb_docs.hermitix.seed.web.Json.of(root);
    }

    @SuppressWarnings("unchecked")
    static Task fromJson(String json) {
        Map<String, Object> root = (Map<String, Object>) new Yaml().load(json);
        if (root == null) {
            throw new IllegalArgumentException("任务 JSON 为空");
        }
        ScriptDef script = scriptOf((Map<String, Object>) root.get("script"));
        OutputDef output = outputOf((Map<String, Object>) root.get("output"));
        return new Task(script,
                text(root.get("entity")),
                number(root.get("rowStart")),
                number(root.get("rowEnd")),
                number(root.get("seed")),
                stringParams(root.get("params")),
                output,
                Path.of(text(root.get("target"))),
                (int) number(root.get("shards") == null ? 1 : root.get("shards")),
                root.get("dictBase") == null ? null
                        : Path.of(text(root.get("dictBase"))),
                text(root.get("dictEncoding")),
                text(root.get("nodeId")));
    }

    static String toJson(TaskResult result) {
        Map<String, Object> root = new LinkedHashMap<>();
        if (result.artifact() != null) {
            root.put("artifact", result.artifact());
        }
        root.put("rows", result.rows());
        if (result.sha256() != null) {
            root.put("sha256", result.sha256());
        }
        List<String> problems = new ArrayList<>(result.problems());
        if (!problems.isEmpty()) {
            root.put("problems", problems);
        }
        return com.bb_docs.hermitix.seed.web.Json.of(root);
    }

    @SuppressWarnings("unchecked")
    static TaskResult fromJsonResult(String json) {
        Map<String, Object> root = (Map<String, Object>) new Yaml().load(json);
        if (root == null) {
            throw new IllegalArgumentException("结果 JSON 为空");
        }
        String artifact = text(root.get("artifact"));   // 允许缺失 = 无产物
        long rows = (long) number(root.get("rows") == null ? 0 : root.get("rows"));
        String sha = text(root.get("sha256"));
        List<String> problems = new ArrayList<>();
        if (root.get("problems") instanceof List<?> list) {
            for (Object o : list) {
                problems.add(String.valueOf(o));
            }
        }
        return new TaskResult(artifact, rows, sha, problems);
    }

    // ---- 模型与 Map 互转 ----

    private static Map<String, Object> script(ScriptDef def) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("name", def.name());
        m.put("dicts", dicts(def.dicts()));
        m.put("entities", entities(def.entities()));
        return m;
    }

    @SuppressWarnings("unchecked")
    private static ScriptDef scriptOf(Map<String, Object> m) {
        List<DictDef> dicts = new ArrayList<>();
        if (m.get("dicts") instanceof List<?> list) {
            for (Object o : list) {
                dicts.add(dictOf((Map<String, Object>) o));
            }
        }
        List<EntityDef> entities = new ArrayList<>();
        if (m.get("entities") instanceof List<?> list) {
            for (Object o : list) {
                entities.add(entityOf((Map<String, Object>) o));
            }
        }
        return new ScriptDef(text(m.get("name")), dicts, entities);
    }

    private static List<Map<String, Object>> dicts(List<DictDef> defs) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (DictDef d : defs) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("name", d.name());
            m.put("source", d.source());
            m.put("values", d.values() == null ? List.of() : d.values());
            m.put("path", d.path());
            out.add(m);
        }
        return out;
    }

    private static DictDef dictOf(Map<String, Object> m) {
        List<String> values = new ArrayList<>();
        if (m.get("values") instanceof List<?> list) {
            for (Object o : list) {
                values.add(String.valueOf(o));
            }
        }
        return new DictDef(text(m.get("name")), text(m.get("source")), values, text(m.get("path")));
    }

    private static List<Map<String, Object>> entities(List<EntityDef> defs) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (EntityDef e : defs) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("name", e.name());
            m.put("rows", e.rows());
            List<Map<String, Object>> fields = new ArrayList<>();
            for (FieldDef f : e.fields()) {
                Map<String, Object> fm = new LinkedHashMap<>();
                fm.put("name", f.name());
                fm.put("type", f.type());
                fm.put("params", new LinkedHashMap<>(f.params()));
                fields.add(fm);
            }
            m.put("fields", fields);
            List<Map<String, Object>> outputs = new ArrayList<>();
            for (OutputDef o : e.outputs()) {
                outputs.add(output(o));
            }
            m.put("outputs", outputs);
            out.add(m);
        }
        return out;
    }

    private static EntityDef entityOf(Map<String, Object> m) {
        List<FieldDef> fields = new ArrayList<>();
        if (m.get("fields") instanceof List<?> list) {
            for (Object o : list) {
                Map<String, Object> fm = (Map<String, Object>) o;
                fields.add(new FieldDef(text(fm.get("name")), text(fm.get("type")),
                        params(fm.get("params"))));
            }
        }
        List<OutputDef> outputs = new ArrayList<>();
        if (m.get("outputs") instanceof List<?> list) {
            for (Object o : list) {
                outputs.add(outputOf((Map<String, Object>) o));
            }
        }
        return new EntityDef(text(m.get("name")), number(m.get("rows")), fields, outputs);
    }

    private static Map<String, Object> output(OutputDef def) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("name", def.name());
        m.put("sink", def.sink());
        m.put("path", def.path());
        m.put("options", new LinkedHashMap<>(def.options()));
        return m;
    }

    private static OutputDef outputOf(Map<String, Object> m) {
        return new OutputDef(text(m.get("name")), text(m.get("sink")), text(m.get("path")),
                params(m.get("options")));
    }

    /** 参数原样透传（见类注释：定型交给内核，不在这里猜类型）。 */
    @SuppressWarnings("unchecked")
    private static Map<String, Object> params(Object raw) {
        if (!(raw instanceof Map<?, ?> map)) {
            return Map.of();
        }
        Map<String, Object> out = new LinkedHashMap<>();
        for (Map.Entry<?, ?> e : map.entrySet()) {
            out.put(String.valueOf(e.getKey()), e.getValue());
        }
        return out;
    }

    /** 参数规整为 {@code Map<String,String>}（与 {@code RunOptions.params} 同口径）。 */
    @SuppressWarnings("unchecked")
    private static Map<String, String> stringParams(Object raw) {
        if (!(raw instanceof Map<?, ?> map)) {
            return Map.of();
        }
        Map<String, String> out = new LinkedHashMap<>();
        for (Map.Entry<?, ?> e : map.entrySet()) {
            out.put(String.valueOf(e.getKey()), String.valueOf(e.getValue()));
        }
        return out;
    }

    /** 取 Map 里的列表字段；不存在或不是列表时返回 null。 */
    private static List<?> listOf(Map<String, Object> m, String key) {
        Object v = m.get(key);
        return v instanceof List<?> list ? list : null;
    }

    private static String text(Object v) {
        return v == null ? null : String.valueOf(v);
    }

    private static long number(Object v) {
        return v instanceof Number n ? n.longValue() : Long.parseLong(String.valueOf(v).trim());
    }
}

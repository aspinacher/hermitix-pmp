package com.bb_docs.hermitix.load.scenario;

import org.yaml.snakeyaml.Yaml;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;

/**
 * 场景装载器——Go 版 {@code internal/scenario.Load} 的 Java 对应。
 *
 * 流程逐条对齐 Go：读文件 → snakeyaml 解出顶层 Map → 手工绑定到
 * {@link Scenario}（绑定即 Go 的 yaml tag 映射）→ 未知顶层键告警 →
 * 补零值默认 → ${VAR} 展开 → validate。
 *
 * 为什么手工绑定而不是 snakeyaml 直接 bean-mapping：Sinks 段要兼容
 * `sinks: [term, json]` 字符串简写（Go 版自定义 UnmarshalYAML 的行为），
 * 绑定层顺手处理，不用为它写一套 Constructor 扩展。
 */
public final class ScenarioLoader {

    private static final Logger LOG = LoggerFactory.getLogger(ScenarioLoader.class);

    /** 顶层合法段——Go 版从结构体 yaml tag 反射取，这里就九个，列死不会漂。 */
    private static final List<String> KNOWN_TOP = List.of(
            "name", "script", "pool", "throttle", "rampup", "run",
            "params", "sinks", "sla");

    private ScenarioLoader() {
    }

    public static Scenario load(Path path) throws IOException {
        String raw = Files.readString(path, StandardCharsets.UTF_8);
        return parse(raw);
    }

    /**
     * 场景里<b>显式声明的</b> script.type；没声明返回 null。
     *
     * <p>为什么需要它：脚本type 支持按后缀推断（docs/23 §3）——zip 包不解压
     * 也能认出含 .lua / .groovy / .jar。但推断只在<b>用户没写 type</b>时生效：
     * 写了的必须听用户的（显式配置优先于猜测）。而 {@code load} 出来后 type 已
     * 被补成默认值，无法区分"用户写了"和"默认填的"，所以单独给这个方法。
     */
    public static String declaredType(Path path) throws IOException {
        String raw = Files.readString(path, StandardCharsets.UTF_8);
        Object rootObj = new Yaml().load(raw);
        if (!(rootObj instanceof Map<?, ?> root)) {
            return null;
        }
        Object script = root.get("script");
        if (!(script instanceof Map<?, ?> sc)) {
            return null;
        }
        Object t = sc.get("type");
        if (t == null) {
            return null;
        }
        String v = String.valueOf(t).trim();
        return v.isEmpty() ? null : v;
    }

    public static Scenario parse(String raw) {
        Object rootObj = new Yaml().load(raw);
        if (!(rootObj instanceof Map)) {
            throw new ScenarioException("解析场景 YAML 失败:顶层不是对象");
        }
        Map<String, Object> root = castMap(rootObj);

        warnUnknownKeys(root);

        Scenario s = Scenario.defaults();
        bind(s, root);
        s.applyZeroValueDefaults();
        s.expandEnvVars();
        s.validate();
        return s;
    }

    private static void bind(Scenario s, Map<String, Object> root) {
        s.name = Str.str(root, "name");

        if (Str.map(root, "script") instanceof Map<String, Object> sc) {
            s.script.type = Str.str(sc, "type");
            s.script.path = Str.str(sc, "path");
            s.script.name = Str.str(sc, "name");
            if (Str.map(sc, "protocol") instanceof Map<String, Object> pr) {
                s.script.protocol.driver = Str.str(pr, "driver");
                s.script.protocol.mode = Str.str(pr, "mode");
                // Options 是协议自定义参数的**透传**（endpoint 等）：
                // 逐个建模到 scenario 会让每加一个选项都改公共结构（Go 侧
                // 同一理由）。漏绑它的症状很隐蔽：endpoint 落到默认值，
                // 插件连的是 127.0.0.1:80，报"连接超时"而完全指不到配置。
                if (pr.get("options") instanceof Map<?, ?> om) {
                    for (var e : om.entrySet()) {
                        s.script.protocol.options.put(String.valueOf(e.getKey()),
                                String.valueOf(e.getValue()));
                    }
                }
                // browser 段阶段 4 结构化(浏览器模式 Java 未实现)。
            }
        }

        if (Str.map(root, "pool") instanceof Map<String, Object> po) {
            if (Str.map(po, "workers") instanceof Map<String, Object> w) {
                s.pool.workers.compose = Str.intOf(w, "compose");
                s.pool.workers.send = Str.intOf(w, "send");
            }
            s.pool.users = Str.intOf(po, "users");
            if (Str.map(po, "queue") instanceof Map<String, Object> q) {
                s.pool.queue.request = Str.intOf(q, "request");
                s.pool.queue.response = Str.intOf(q, "response");
            }
        }

        if (Str.map(root, "throttle") instanceof Map<String, Object> th) {
            s.throttle.mode = Str.str(th, "mode");
            s.throttle.tps = Str.intOf(th, "tps");
        }

        if (Str.map(root, "rampup") instanceof Map<String, Object> ra) {
            s.rampup.mode = Str.str(ra, "mode");
            s.rampup.rampupSec = Str.intOf(ra, "rampupSec");
            if (Str.map(ra, "step") instanceof Map<String, Object> st) {
                s.rampup.step.everySec = Str.intOf(st, "everySec");
                s.rampup.step.addUsers = Str.intOf(st, "addUsers");
            }
        }

        if (Str.map(root, "run") instanceof Map<String, Object> ru) {
            s.run.mode = Str.str(ru, "mode");
            s.run.durationSec = Str.intOf(ru, "durationSec");
            s.run.iterations = Str.intOf(ru, "iterations");
        }

        bindParams(s, root);
        bindSinks(s, root);
        bindSla(s, root);
    }

    private static void bindParams(Scenario s, Map<String, Object> root) {
        List<Object> list = Str.list(root, "params");
        if (list == null) {
            return;
        }
        for (Object o : list) {
            if (o instanceof Map) {
                s.params.add(Param.fromMap(castMap(o)));
            }
        }
    }

    /** 兼容 `sinks: [term]` 与 `sinks: [{type: json, dir: ./r}]` 两种写法。 */
    private static void bindSinks(Scenario s, Map<String, Object> root) {
        List<Object> list = Str.list(root, "sinks");
        if (list == null) {
            return;
        }
        for (Object o : list) {
            if (o instanceof String type) {
                s.sinks.add(Sink.of(type));
            } else if (o instanceof Map) {
                s.sinks.add(Sink.fromMap(castMap(o)));
            }
        }
    }

    private static void bindSla(Scenario s, Map<String, Object> root) {
        List<Object> list = Str.list(root, "sla");
        if (list == null) {
            return;
        }
        for (Object o : list) {
            if (o instanceof Map) {
                s.sla.add(Sla.fromMap(castMap(o)));
            }
        }
    }

    /**
     * 未知顶层键必须说出来:宽松解析会静默吞掉,压测照跑、报表正常,
     * 只是那一项不生效——Go 侧为这个付过好几次代价(ringBuffer、
     * txIncludeCompose 都躺过)。只警告不报错:报错会让存量场景突然起不来。
     */
    private static void warnUnknownKeys(Map<String, Object> root) {
        TreeSet<String> unknown = new TreeSet<>();
        for (String k : root.keySet()) {
            if (!KNOWN_TOP.contains(k)) {
                unknown.add(k);
            }
        }
        for (String k : unknown) {
            LOG.warn("场景: 顶层字段 \"{}\" 未被识别，已忽略（拼错了？还是这个版本还没实现该功能）", k);
        }
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> castMap(Object o) {
        return (Map<String, Object>) o;
    }

    /** 场景配置不合法——Go 版 validate 的错误都归这个类型。 */
    public static final class ScenarioException extends RuntimeException {
        public ScenarioException(String message) {
            super(message);
        }
    }
}

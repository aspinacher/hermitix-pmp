package com.bb_docs.hermitix.seed.service;

import com.bb_docs.hermitix.seed.spi.model.EntityDef;
import com.bb_docs.hermitix.seed.spi.model.OutputDef;
import com.bb_docs.hermitix.seed.spi.model.ScriptDef;
import org.yaml.snakeyaml.Yaml;

import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 工作区配置（{@code hermitix-seed.yaml}，见 docs/09 §1、docs/20）：提供默认值，并把
 * {@code profile} 之类的「语法糖」展开为输出端的实际参数。
 *
 * <p>支持的键：{@code encoding}（默认输出编码）、{@code outputRoot}（产出根目录）、
 * {@code batch.dirPattern}（批次目录模板）、{@code database.profiles.<名>}（数据库连接，
 * 供 jdbc 输出端的 {@code profile} 引用）。密码仍只存环境变量名（{@code passwordEnv}）。
 */
public final class WorkspaceConfig {

    public static final String FILE_NAME = "hermitix-seed.yaml";
    public static final String DEFAULT_BATCH_PATTERN = "{date:yyyyMMdd}_{time:HHmmss}_{batch}";

    /** 需要默认编码的输出端（文本类）。 */
    private static final Set<String> TEXT_SINKS = Set.of("fixed-file", "csv");

    private final Charset defaultEncoding;
    private final String outputRoot;
    private final String batchPattern;
    private final Map<String, Map<String, Object>> dbProfiles;
    private final PluginPolicy pluginPolicy;
    private final com.bb_docs.hermitix.seed.service.exec.NodeRegistry nodes;

    private WorkspaceConfig(Charset defaultEncoding, String outputRoot, String batchPattern,
                            Map<String, Map<String, Object>> dbProfiles, PluginPolicy pluginPolicy,
                            com.bb_docs.hermitix.seed.service.exec.NodeRegistry nodes) {
        this.defaultEncoding = defaultEncoding;
        this.outputRoot = outputRoot;
        this.batchPattern = batchPattern;
        this.dbProfiles = dbProfiles;
        this.pluginPolicy = pluginPolicy;
        this.nodes = nodes;
    }

    public static WorkspaceConfig defaults() {
        return new WorkspaceConfig(StandardCharsets.UTF_8, "output", DEFAULT_BATCH_PATTERN,
                Map.of(), PluginPolicy.allowAll(),
                com.bb_docs.hermitix.seed.service.exec.NodeRegistry.from(null));
    }

    /** 读工作区配置；文件不存在时返回内置默认。 */
    public static WorkspaceConfig load(Path workspaceDir) {
        Path file = workspaceDir.resolve(FILE_NAME);
        if (!Files.exists(file)) {
            return defaults();
        }
        Object loaded;
        try {
            // 配置文件自身也有编码问题，但它**不能**声明自己的编码——这是先有鸡还是蛋。
            // 故按 UTF-8 优先探测，失败再试 GBK/GB18030（复用样例反推的同一套候选，
            // 见 TextReader.CANDIDATES）：实测中文注释的 GBK 配置此前只报
            // 「无法读取工作区配置」，不说编码不符，用户无从下手。
            loaded = new Yaml().load(com.bb_docs.hermitix.seed.infer.TextReader.readRaw(file).text());
        } catch (Exception e) {
            // readRaw 已把 IO 失败与「候选编码全都不匹配」都转成 RuntimeException，
            // 这里只需补一句「试过哪些编码」，让用户知道下一步该改什么。
            throw new IllegalStateException("无法读取工作区配置：" + file
                    + "（已按 UTF-8/GBK/GB18030 探测编码仍无法解码："
                    + e.getMessage() + "）", e);
        }
        if (!(loaded instanceof Map<?, ?> map)) {
            throw new IllegalArgumentException("工作区配置格式不正确（应为键值对）：" + file);
        }

        String encoding = text(map.get("encoding"));
        String outputRoot = text(map.get("outputRoot"));
        String batchPattern = null;
        if (map.get("batch") instanceof Map<?, ?> batch) {
            batchPattern = text(batch.get("dirPattern"));
        }

        Map<String, Map<String, Object>> profiles = new LinkedHashMap<>();
        if (map.get("database") instanceof Map<?, ?> database
                && database.get("profiles") instanceof Map<?, ?> list) {
            for (Map.Entry<?, ?> entry : list.entrySet()) {
                if (entry.getValue() instanceof Map<?, ?> values) {
                    Map<String, Object> profile = new LinkedHashMap<>();
                    for (Map.Entry<?, ?> v : values.entrySet()) {
                        profile.put(String.valueOf(v.getKey()), v.getValue());
                    }
                    profiles.put(String.valueOf(entry.getKey()), profile);
                }
            }
        }

        return new WorkspaceConfig(
                encoding == null ? StandardCharsets.UTF_8 : Charset.forName(encoding),
                outputRoot == null ? "output" : outputRoot,
                batchPattern == null ? DEFAULT_BATCH_PATTERN : batchPattern,
                profiles,
                pluginPolicy(map.get("plugins")),
                com.bb_docs.hermitix.seed.service.exec.NodeRegistry.from(map.get("nodes")));
    }

    /** {@code plugins: {enforceWhitelist: true, whitelist: [id, ...]}}（见 docs/06 §9）。 */
    private static PluginPolicy pluginPolicy(Object plugins) {
        if (!(plugins instanceof Map<?, ?> map)) {
            return PluginPolicy.allowAll();
        }
        boolean enforce = Boolean.parseBoolean(String.valueOf(map.get("enforceWhitelist")));
        Set<String> whitelist = new LinkedHashSet<>();
        if (map.get("whitelist") instanceof List<?> list) {
            for (Object item : list) {
                whitelist.add(String.valueOf(item));
            }
        }
        return new PluginPolicy(enforce, whitelist);
    }

    /** 把配置作为默认值应用到脚本：补默认编码、展开数据库 profile 引用。 */
    public ScriptDef apply(ScriptDef script) {
        List<EntityDef> entities = new ArrayList<>(script.entities().size());
        for (EntityDef entity : script.entities()) {
            List<OutputDef> outputs = new ArrayList<>(entity.outputs().size());
            for (OutputDef output : entity.outputs()) {
                outputs.add(apply(output));
            }
            entities.add(new EntityDef(entity.name(), entity.rows(), entity.fields(), outputs));
        }
        return new ScriptDef(script.name(), script.dicts(), entities);
    }

    private OutputDef apply(OutputDef output) {
        Map<String, Object> options = new LinkedHashMap<>(output.options());
        if (TEXT_SINKS.contains(output.sink())) {
            options.putIfAbsent("encoding", defaultEncoding.name());
        }
        Object profileName = options.get("profile");
        if (profileName != null) {
            Map<String, Object> profile = dbProfiles.get(String.valueOf(profileName));
            if (profile == null) {
                throw new IllegalArgumentException("未定义数据库 profile：" + profileName);
            }
            for (Map.Entry<String, Object> entry : profile.entrySet()) {
                options.putIfAbsent(entry.getKey(), entry.getValue());
            }
        }
        return new OutputDef(output.name(), output.sink(), output.path(), options);
    }

    public Charset defaultEncoding() {
        return defaultEncoding;
    }

    public String outputRoot() {
        return outputRoot;
    }

    public String batchPattern() {
        return batchPattern;
    }

    public Set<String> profileNames() {
        return Set.copyOf(dbProfiles.keySet());
    }

    public PluginPolicy pluginPolicy() {
        return pluginPolicy;
    }

    /** 执行节点表（{@code nodes:} 段）；空表表示只用本进程执行。 */
    public com.bb_docs.hermitix.seed.service.exec.NodeRegistry nodes() {
        return nodes;
    }

    private static String text(Object v) {
        return v == null ? null : String.valueOf(v);
    }
}

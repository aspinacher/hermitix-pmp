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

/**
 * **系统 / 项目 / 迭代**三层模型（docs/33）：数据目录下的注册表读写。
 *
 * <pre>
 * &lt;数据目录&gt;/
 * ├── systems.yaml                    ← 系统注册表：当前项目
 * └── projects/&lt;项目名&gt;/registry.yaml  ← 项目注册表：迭代清单 + 当前迭代
 * </pre>
 *
 * <p>**兼容旧工作区（零迁移）**：数据目录下没有 {@code systems.yaml} 时，
 * {@link #resolve} 视整个目录为隐式项目「default」的当前迭代——行为与
 * 三层模型引入前完全一致。老用户无感。
 *
 * <p>**目录名即标识**：项目名/迭代名不做语义约束（{@code V2.4}、{@code 2026Q4}、
 * {@code hotfix-x} 都行），但必须是安全的目录名（不含路径分隔符、不等于 . ..）——
 * 它会被拼进路径，恶意名字等于路径穿越。
 */
public final class ProjectRegistry {

    /** 系统注册表文件名。 */
    public static final String SYSTEMS_FILE = "systems.yaml";
    /** 项目注册表文件名（每个项目目录下一份）。 */
    public static final String REGISTRY_FILE = "registry.yaml";
    /** 迭代目录名。 */
    public static final String ITERATIONS_DIR = "iterations";
    /** 项目目录名。 */
    public static final String PROJECTS_DIR = "projects";
    /** 隐式项目名（旧工作区兼容）。 */
    public static final String DEFAULT_PROJECT = "default";
    /** 隐式迭代名（旧工作区兼容）。 */
    public static final String DEFAULT_ITERATION = "current";

    private final Path dataDir;

    private ProjectRegistry(Path dataDir) {
        this.dataDir = dataDir;
    }

    /** 以数据目录建注册表（不读盘；读操作各自惰性）。 */
    public static ProjectRegistry at(Path dataDir) {
        return new ProjectRegistry(dataDir.toAbsolutePath().normalize());
    }

    // ---- 查询 ----

    /** 数据目录是否已是三层形态（有 systems.yaml）。false = 旧工作区（隐式 default）。 */
    public boolean isMultiProject() {
        return Files.isRegularFile(dataDir.resolve(SYSTEMS_FILE));
    }

    /** 全部项目名（按字母序）。旧工作区返回只有 default 的清单。 */
    public List<String> projects() {
        if (!isMultiProject()) {
            return List.of(DEFAULT_PROJECT);
        }
        List<String> names = new ArrayList<>();
        Path dir = dataDir.resolve(PROJECTS_DIR);
        if (Files.isDirectory(dir)) {
            try (var stream = Files.newDirectoryStream(dir)) {
                for (Path p : stream) {
                    if (Files.isDirectory(p) && Files.isRegularFile(p.resolve(REGISTRY_FILE))) {
                        names.add(p.getFileName().toString());
                    }
                }
            } catch (IOException e) {
                throw new UncheckedIOException("读项目目录失败：" + dir, e);
            }
        }
        names.sort(String::compareTo);
        return names;
    }

    /** 当前项目（systems.yaml 的 current；缺省取清单第一个）。 */
    public String currentProject() {
        if (!isMultiProject()) {
            return DEFAULT_PROJECT;
        }
        Map<String, Object> system = readYaml(dataDir.resolve(SYSTEMS_FILE));
        String current = scalar(system, "current");
        if (current != null && !current.isBlank()) {
            return current;
        }
        List<String> names = projects();
        if (names.isEmpty()) {
            throw new IllegalStateException("系统注册表没有项目——先创建一个项目");
        }
        return names.get(0);
    }

    /** 项目的全部迭代名（按字母序）。 */
    public List<String> iterations(String project) {
        requireSafeName(project, "项目名");
        if (!isMultiProject()) {
            return List.of(DEFAULT_ITERATION);
        }
        List<String> names = new ArrayList<>();
        Path dir = iterationsDir(project);
        if (Files.isDirectory(dir)) {
            try (var stream = Files.newDirectoryStream(dir)) {
                for (Path p : stream) {
                    if (Files.isDirectory(p)) {
                        names.add(p.getFileName().toString());
                    }
                }
            } catch (IOException e) {
                throw new UncheckedIOException("读迭代目录失败：" + dir, e);
            }
        }
        names.sort(String::compareTo);
        return names;
    }

    /** 项目注册表里的当前迭代（缺省取清单最后一个——新迭代在最前才对？按字母序最后）。 */
    public String currentIteration(String project) {
        requireSafeName(project, "项目名");
        if (!isMultiProject()) {
            return DEFAULT_ITERATION;
        }
        Path registry = dataDir.resolve(PROJECTS_DIR).resolve(project).resolve(REGISTRY_FILE);
        if (!Files.isRegularFile(registry)) {
            throw new IllegalArgumentException("项目不存在或缺少注册表：" + project);
        }
        Map<String, Object> reg = readYaml(registry);
        String current = scalar(reg, "current");
        if (current != null && !current.isBlank()) {
            return current;
        }
        List<String> names = iterations(project);
        if (names.isEmpty()) {
            throw new IllegalStateException("项目 " + project + " 没有迭代——先创建一个迭代");
        }
        return names.get(names.size() - 1);
    }

    /**
     * 解析「当前项目 + 当前迭代」到实际工作区目录。
     *
     * <p>旧工作区（无 systems.yaml）返回数据目录本身——兼容零迁移。
     */
    public Path resolve() {
        if (!isMultiProject()) {
            return dataDir;
        }
        return iterationDir(currentProject(), currentIteration(currentProject()));
    }

    public Path iterationDir(String project, String iteration) {
        requireSafeName(project, "项目名");
        requireSafeName(iteration, "迭代名");
        if (!isMultiProject()) {
            return dataDir;
        }
        return dataDir.resolve(PROJECTS_DIR).resolve(project)
                .resolve(ITERATIONS_DIR).resolve(iteration);
    }

    // ---- 变更 ----

    /**
     * 创建项目：建目录骨架 + 注册表，并把系统当前项目指向它。
     * 已存在时报错（创建是显式动作，静默复用会掩盖打错名字）。
     */
    public void createProject(String project) {
        requireSafeName(project, "项目名");
        if (!isMultiProject()) {
            throw new IllegalStateException(
                    "当前数据目录是旧工作区形态（无 " + SYSTEMS_FILE + "）；"
                            + "升级到多项目请先创建 " + SYSTEMS_FILE + "（手工或迁移命令）");
        }
        Path dir = dataDir.resolve(PROJECTS_DIR).resolve(project);
        if (Files.exists(dir)) {
            throw new IllegalArgumentException("项目已存在：" + project);
        }
        try {
            Files.createDirectories(dataDir.resolve(PROJECTS_DIR).resolve(project)
                    .resolve(ITERATIONS_DIR).resolve(placeholderIteration()));
            writeYaml(dir.resolve(REGISTRY_FILE), Map.of(
                    "current", placeholderIteration(),
                    "created", java.time.LocalDate.now().toString()));
        } catch (IOException e) {
            throw new UncheckedIOException("创建项目失败：" + project, e);
        }
        setCurrentProject(project);
    }

    /** 创建迭代：在项目下建迭代目录骨架，并把当前迭代指向它。 */
    public void createIteration(String project, String iteration) {
        requireSafeName(project, "项目名");
        requireSafeName(iteration, "迭代名");
        if (!isMultiProject()) {
            throw new IllegalStateException("旧工作区形态不支持多迭代（无 " + SYSTEMS_FILE + "）");
        }
        Path dir = iterationDir(project, iteration);
        if (Files.exists(dir)) {
            throw new IllegalArgumentException("迭代已存在：" + project + "/" + iteration);
        }
        try {
            Files.createDirectories(dir);
            for (String sub : List.of("scripts", "dicts", "samples", "output")) {
                Files.createDirectories(dir.resolve(sub));
            }
        } catch (IOException e) {
            throw new UncheckedIOException("创建迭代失败：" + dir, e);
        }
        setCurrentIteration(project, iteration);
    }

    /** 切换当前项目。 */
    public void setCurrentProject(String project) {
        requireSafeName(project, "项目名");
        if (!projects().contains(project)) {
            throw new IllegalArgumentException("项目不存在：" + project
                    + "（已有：" + projects() + "）");
        }
        Map<String, Object> system = new LinkedHashMap<>(readYaml(dataDir.resolve(SYSTEMS_FILE)));
        system.put("current", project);
        writeYaml(dataDir.resolve(SYSTEMS_FILE), system);
    }

    /** 切换项目的当前迭代。 */
    public void setCurrentIteration(String project, String iteration) {
        requireSafeName(project, "项目名");
        requireSafeName(iteration, "迭代名");
        Path registry = dataDir.resolve(PROJECTS_DIR).resolve(project).resolve(REGISTRY_FILE);
        if (!Files.isRegularFile(registry)) {
            throw new IllegalArgumentException("项目不存在或缺少注册表：" + project);
        }
        Map<String, Object> reg = new LinkedHashMap<>(readYaml(registry));
        reg.put("current", iteration);
        writeYaml(registry, reg);
    }

    /** 新项目的首个迭代名（也是 createProject 时的占位）。 */
    private static String placeholderIteration() {
        return java.time.LocalDate.now().format(
                java.time.format.DateTimeFormatter.ofPattern("yyyyMM"));
    }

    // ---- 辅助 ----

    private Path iterationsDir(String project) {
        return dataDir.resolve(PROJECTS_DIR).resolve(project).resolve(ITERATIONS_DIR);
    }

    /** 项目/迭代名会拼进路径：拦住路径穿越（docs/33 的安全前提）。 */
    private static void requireSafeName(String name, String what) {
        if (name == null || name.isBlank()
                || name.equals(".") || name.equals("..")
                || name.contains("/") || name.contains("\\")
                || name.contains(":")) {
            throw new IllegalArgumentException(what + "含非法字符（不能为空、. .. 或含 / \\ :）：" + name);
        }
    }

    /**
     * 取注册表里的字符串值，容忍 **YAML 标量类型**。
     *
     * <p>手写 {@code current: 202611} 时 SnakeYAML 按 **Integer** 解析（不是 String），
     * 早先的 {@code instanceof String} 检查直接失败、静默走兜底分支
     * （取字母序最后一个迭代）——用户明明写了 202611，引擎却开到 V2.4，
     * 且没有任何提示（2026-11-15 实测抓到）。写入侧 Yaml().dump 会给
     * 字符串加引号所以自家产物不受影响，但用户**一定会手改这两个文件**。
     *
     * @return 标量的字符串形态；键不存在或值为 null 时返回 null
     */
    private static String scalar(Map<String, Object> map, String key) {
        Object value = map.get(key);
        return value == null ? null : String.valueOf(value);
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> readYaml(Path file) {
        if (!Files.isRegularFile(file)) {
            return Map.of();
        }
        try {
            Object loaded = new Yaml().load(Files.readString(file, StandardCharsets.UTF_8));
            return loaded instanceof Map ? (Map<String, Object>) loaded : Map.of();
        } catch (IOException e) {
            throw new UncheckedIOException("读注册表失败：" + file, e);
        }
    }

    private static void writeYaml(Path file, Map<String, Object> data) {
        try {
            Files.createDirectories(file.getParent());
            try (var writer = Files.newBufferedWriter(file, StandardCharsets.UTF_8)) {
                new Yaml().dump(data, writer);
            }
        } catch (IOException e) {
            throw new UncheckedIOException("写注册表失败：" + file, e);
        }
    }
}

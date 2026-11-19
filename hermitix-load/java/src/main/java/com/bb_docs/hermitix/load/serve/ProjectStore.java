package com.bb_docs.hermitix.load.serve;

import com.bb_docs.hermitix.load.json.Json;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 项目（多项目定位的核心）。
 *
 * <p><b>为什么需要</b>：项目定位是"给很多项目的多次迭代使用"——
 * 所有场景/脚本/产物混在一个目录里，第二个项目的场景会污染第一个，
 * 迭代历史也看不清哪个项目跑过什么。LoadRunner 的做法是 Controller
 * 管多套场景，JMeter 的做法是一个项目一个目录；这里取后者（更简单、
 * 更易备份迁移），并让桌面能在一个引擎里切换项目。
 *
 * <p><b>布局</b>：
 * <pre>
 * <工作目录>/
 *   scenarios/ scripts/ out/      ← default 项目(兼容既有布局)
 *   projects/<项目名>/
 *     scenarios/ scripts/ out/
 * </pre>
 * default 项目直接用工作目录根——既有场景/产物继续可用，不需要迁移。
 */
public final class ProjectStore {

    /** default 项目名（映射到工作目录根，兼容既有布局）。 */
    public static final String DEFAULT = "default";

    private final Path workDir;
    private volatile String current = DEFAULT;

    public ProjectStore(Path workDir) {
        this.workDir = workDir == null ? Path.of("") : workDir.toAbsolutePath().normalize();
    }

    /** 当前项目名。 */
    public String current() {
        return current;
    }

    /** 当前项目的根目录。 */
    public Path root() {
        if (DEFAULT.equals(current)) {
            return workDir;
        }
        return workDir.resolve("projects").resolve(current).normalize();
    }

    /**
     * 切换项目。会自动建好目录骨架(scenarios/scripts/out)——
     * 切换到一个不存在的新项目 = 新建项目。
     */
    public void select(String name) throws IOException {
        if (name == null || name.isBlank()) {
            throw new IllegalArgumentException("项目名不能为空");
        }
        String clean = name.trim();
        if (clean.contains("/") || clean.contains("\\") || clean.contains("..")) {
            throw new IllegalArgumentException("项目名非法: " + name);
        }
        if (!DEFAULT.equals(clean)) {
            Path r = workDir.resolve("projects").resolve(clean).normalize();
            if (!r.startsWith(workDir.resolve("projects"))) {
                throw new IllegalArgumentException("项目名越界: " + name);
            }
            Files.createDirectories(r.resolve("scenarios"));
            Files.createDirectories(r.resolve("scripts"));
            Files.createDirectories(r.resolve("out"));
        }
        current = clean;
    }

    /** 按名字取项目根(复制场景时需要源项目根)。 */
    public Path rootOf(String name) {
        if (name == null || name.isBlank() || DEFAULT.equals(name)) {
            return workDir;
        }
        return workDir.resolve("projects").resolve(name).normalize();
    }

    /**
     * 重命名后修正 current 指针(原来指向旧名 → 指向不存在的项目,
     * 实测重命名后列表里 current 全是 false)。
     */
    public void renamed(String from, String to) {
        if (from.equals(current)) {
            current = to;
        }
    }

    /** 删除后:若删的是当前项目,回落到 default(否则指针指向空项目)。 */
    public void deleted(String name) {
        if (name.equals(current)) {
            current = DEFAULT;
        }
    }

    /** 项目列表(default 恒在,其余来自 projects/ 下的子目录)。 */
    public List<Map<String, Object>> list() {
        List<Map<String, Object>> out = new ArrayList<>();
        Map<String, Object> def = new LinkedHashMap<>();
        def.put("name", DEFAULT);
        def.put("current", DEFAULT.equals(current));
        def.put("scenarios", countScenarios(workDir));
        out.add(def);
        Path projects = workDir.resolve("projects");
        if (Files.isDirectory(projects)) {
            try (var ds = Files.list(projects)) {
                ds.filter(Files::isDirectory)
                        .sorted((a, b) -> a.getFileName().toString()
                                .compareTo(b.getFileName().toString()))
                        .forEach(p -> {
                            Map<String, Object> m = new LinkedHashMap<>();
                            String n = p.getFileName().toString();
                            m.put("name", n);
                            m.put("current", n.equals(current));
                            m.put("scenarios", countScenarios(p));
                            out.add(m);
                        });
            } catch (IOException ignored) {
            }
        }
        return out;
    }

    private int countScenarios(Path root) {
        Path dir = root.resolve("scenarios");
        if (!Files.isDirectory(dir)) {
            return 0;
        }
        try (var ds = Files.list(dir)) {
            return (int) ds.filter(Files::isRegularFile).count();
        } catch (IOException e) {
            return 0;
        }
    }

    /** 状态(供 /api/project/select 响应)。 */
    public Map<String, Object> status() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("current", current);
        m.put("root", root().toString());
        return m;
    }

    @Override
    public String toString() {
        return "ProjectStore{" + current + " → " + root() + "}";
    }
}

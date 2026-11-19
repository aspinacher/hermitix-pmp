package com.bb_docs.hermitix.load.serve;

import com.bb_docs.hermitix.load.json.Json;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Map;

/**
 * 项目管理（重命名/删除）——项目多了以后，清理与改名是必需操作
 * （此前只有"新建"，项目用完就留着，目录越堆越多）。
 */
public final class ProjectAdmin {

    private ProjectAdmin() {
    }

    /**
     * 重命名项目。default 项目不可重命名（它就是工作目录本身）。
     */
    public static void rename(Path workDir, String from, String to) throws IOException {
        if (from == null || from.isBlank() || to == null || to.isBlank()) {
            throw new IllegalArgumentException("缺少 from 或 to");
        }
        if (ProjectStore.DEFAULT.equals(from)) {
            throw new IllegalArgumentException("default 项目不可重命名（它就是工作目录）");
        }
        Path projects = workDir.toAbsolutePath().normalize().resolve("projects");
        Path src = projects.resolve(from).normalize();
        Path dst = projects.resolve(to).normalize();
        if (!src.startsWith(projects) || !dst.startsWith(projects)) {
            throw new IllegalArgumentException("项目名非法");
        }
        if (!Files.isDirectory(src)) {
            throw new IOException("项目不存在: " + from);
        }
        if (Files.exists(dst)) {
            throw new IOException("目标项目已存在: " + to);
        }
        Files.move(src, dst, StandardCopyOption.ATOMIC_MOVE);
    }

    /**
     * 删除项目（连同它的场景/脚本/产物）。default 项目不可删除。
     *
     * @param wipe 是否连产物一起删（false = 只删场景与脚本，保留结果）
     */
    public static void delete(Path workDir, String name, boolean wipe)
            throws IOException {
        if (name == null || name.isBlank()) {
            throw new IllegalArgumentException("缺少 name");
        }
        if (ProjectStore.DEFAULT.equals(name)) {
            throw new IllegalArgumentException("default 项目不可删除");
        }
        Path projects = workDir.toAbsolutePath().normalize().resolve("projects");
        Path p = projects.resolve(name).normalize();
        if (!p.startsWith(projects) || !Files.isDirectory(p)) {
            throw new IOException("项目不存在: " + name);
        }
        if (!wipe) {
            // 保留产物:删场景与脚本,结果留着供回看
            deleteTree(p.resolve("scenarios"));
            deleteTree(p.resolve("scripts"));
            return;
        }
        deleteTree(p);
    }

    private static void deleteTree(Path dir) throws IOException {
        if (!Files.exists(dir)) {
            return;
        }
        try (var walk = Files.walk(dir)) {
            for (Path p : walk.sorted(java.util.Comparator.reverseOrder()).toList()) {
                Files.deleteIfExists(p);
            }
        }
    }
}

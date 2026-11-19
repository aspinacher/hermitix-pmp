package com.bb_docs.hermitix.orbit.data;

import com.bb_docs.hermitix.orbit.common.ApiException;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

/**
 * 本机磁盘的文件存储（默认后端）。
 *
 * <p>根目录由 `UPLOAD_DIR` 配置（默认 `./var/data/uploads`），按 `namespace/storedName` 存放
 * （如 `perf/12/1712-pay.jmx`）。**多实例部署时各机各存，需要共享请改用 S3 后端。**</p>
 *
 * <p><b>安全</b>：namespace 与文件名都做净化，且解析后必须仍在根目录内——防目录穿越。</p>
 *
 * @author aspinacher
 * @since 2026-10-05
 */
public class LocalFileStore implements FileStore {

    private final Path root;

    public LocalFileStore(String dir) {
        this.root = Paths.get(dir == null || dir.isEmpty() ? "./var/data/uploads" : dir)
                .toAbsolutePath().normalize();
        try {
            Files.createDirectories(root);
        } catch (IOException ex) {
            throw new IllegalStateException("无法创建上传目录：" + root, ex);
        }
    }

    @Override
    public String backend() {
        return "local";
    }

    /** 存储根目录（排查问题用）。 */
    public Path root() {
        return root;
    }

    @Override
    public String save(String namespace, String filename, byte[] content) {
        if (content == null || content.length == 0) {
            throw ApiException.invalid("文件内容为空");
        }
        String relative = buildKey(namespace, filename);
        Path target = resolve(relative);
        try {
            Files.createDirectories(target.getParent());
            Files.write(target, content);
        } catch (IOException ex) {
            throw new IllegalStateException("写入文件失败：" + relative, ex);
        }
        return relative;
    }

    @Override
    public byte[] read(String key) {
        Path path = resolve(key);
        if (!Files.isRegularFile(path)) {
            throw ApiException.notFound("文件不存在");
        }
        try {
            return Files.readAllBytes(path);
        } catch (IOException ex) {
            throw new IllegalStateException("读取文件失败：" + key, ex);
        }
    }

    @Override
    public void delete(String key) {
        if (key == null || key.isEmpty()) {
            return;
        }
        try {
            Files.deleteIfExists(resolve(key));
        } catch (IOException ex) {
            throw new IllegalStateException("删除文件失败：" + key, ex);
        }
    }

    /** 生成存储键：`<净化后的目录>/<时间戳>-<净化后的文件名>`（本地与 S3 用同一套规则）。 */
    public static String buildKey(String namespace, String filename) {
        String cleanDir = sanitizePath(namespace == null || namespace.isEmpty() ? "misc" : namespace);
        String cleanName = (filename == null || filename.isEmpty() ? "file" : filename)
                .replaceAll("[^A-Za-z0-9._-]", "_");
        return cleanDir + "/" + System.currentTimeMillis() + "-" + cleanName;
    }

    /** 相对路径 → 绝对路径；越出根目录一律拒绝。 */
    private Path resolve(String relative) {
        Path path = root.resolve(relative == null ? "" : relative).normalize();
        if (!path.startsWith(root)) {
            throw ApiException.invalid("非法的存储路径");
        }
        return path;
    }

    /** 净化目录：只留字母数字、连字符、下划线与斜杠。 */
    public static String sanitizePath(String namespace) {
        String cleaned = namespace.replaceAll("[^A-Za-z0-9_/-]", "_").replaceAll("\\.+", "_");
        String trimmed = cleaned.replaceAll("^/+|/+$", "");
        return trimmed.isEmpty() ? "misc" : trimmed;
    }
}

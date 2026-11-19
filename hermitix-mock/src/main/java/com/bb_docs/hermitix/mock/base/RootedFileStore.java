package com.bb_docs.hermitix.mock.server.base;

import com.bb_docs.hermitix.mock.server.contract.FileStore;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.List;

/**
 * {@link FileStore} 实现：以 {@code fileRoot} 为根的受限文件存取（M01）。
 *
 * <p>实例为**进程级单例**（引擎持有、各组共享同一引用——对账文件跨组流转是场景本意）；
 * 路径安全：{@code resolve + normalize} 后必须仍以 fileRoot 开头，否则拒做并告警。
 * 写操作记 INFO（产出对账/报送文件是关键动作）；读不记（高频）。
 */
public final class RootedFileStore implements FileStore {

    private static final Logger log = LoggerFactory.getLogger(RootedFileStore.class);

    private final Path root;

    public RootedFileStore(Path root) {
        this.root = root != null ? root.toAbsolutePath().normalize() : Path.of("files").toAbsolutePath().normalize();
    }

    /** 进程的文件根（绝对、归一）。 */
    public Path root() {
        return root;
    }

    /** 解析相对路径并做逃逸校验；非法返回 null（告警一次由调用方记）。 */
    private Path resolve(String relative) {
        if (relative == null || relative.isBlank()) {
            return null;
        }
        Path p = root.resolve(relative).normalize();
        if (!p.startsWith(root)) {
            log.warn("文件路径越出 fileRoot，拒做: {}", relative);
            return null;
        }
        return p;
    }

    @Override
    public List<String> list(String dir) {
        Path d = resolve(dir);
        if (d == null || !Files.isDirectory(d)) {
            return List.of();
        }
        List<String> names = new ArrayList<>();
        try (var stream = Files.list(d)) {
            stream.filter(Files::isRegularFile)
                  .forEach(p -> names.add(p.getFileName().toString()));
        } catch (IOException e) {
            log.warn("列目录失败: {} — {}", dir, e.toString());
        }
        return names;
    }

    @Override
    public String read(String path) {
        Path p = resolve(path);
        if (p == null || !Files.isRegularFile(p)) {
            return null;
        }
        try {
            return Files.readString(p, StandardCharsets.UTF_8);
        } catch (IOException e) {
            log.warn("读文件失败: {} — {}", path, e.toString());
            return null;
        }
    }

    @Override
    public boolean write(String path, String content) {
        return doWrite(path, content, false);
    }

    @Override
    public boolean append(String path, String content) {
        return doWrite(path, content, true);
    }

    private boolean doWrite(String path, String content, boolean append) {
        Path p = resolve(path);
        if (p == null) {
            return false;
        }
        try {
            if (p.getParent() != null) {
                Files.createDirectories(p.getParent());
            }
            if (append) {
                Files.writeString(p, content != null ? content : "",
                    StandardCharsets.UTF_8, StandardOpenOption.CREATE, StandardOpenOption.APPEND);
            } else {
                Files.writeString(p, content != null ? content : "", StandardCharsets.UTF_8);
            }
            log.info("文件{}: {}（{} 字符）", append ? "追加" : "写入", path,
                content != null ? content.length() : 0);
            return true;
        } catch (IOException e) {
            log.warn("写文件失败: {} — {}", path, e.toString());
            return false;
        }
    }

    @Override
    public boolean exists(String path) {
        Path p = resolve(path);
        return p != null && Files.exists(p);
    }

    @Override
    public boolean delete(String path) {
        Path p = resolve(path);
        if (p == null) {
            return false;
        }
        try {
            Files.deleteIfExists(p);
            return true;
        } catch (IOException e) {
            log.warn("删除文件失败: {} — {}", path, e.toString());
            return false;
        }
    }
}

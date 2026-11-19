package com.bb_docs.hermitix.orbit.plugin;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.util.Enumeration;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * 插件包（`*.zip`）的解压。
 *
 * <p>插件包是「**包根即插件根**」的压缩包，解压到工作目录后即可按插件目录装载。
 * 每次解压先清空目标目录，保证装载到的是**这一次**的内容，而不是上次残留的混合体。</p>
 *
 * <p><b>Zip Slip 防护</b>：逐个条目校验解压后的规范化路径仍在目标目录内，否则直接拒绝——
 * 一个精心构造的 `../../x` 条目本可以写到目标目录之外。</p>
 *
 * @author aspinacher
 * @since 2026-10-04
 */
public final class PluginArchives {

    private PluginArchives() {
    }

    /**
     * 解压插件包到工作目录。
     *
     * @param zipFile 插件包
     * @param target 目标目录（存在则先清空）
     * @return 目标目录
     * @throws SecurityException 包内条目越出目标目录
     */
    public static File extract(File zipFile, File target) throws IOException {
        deleteQuietly(target);
        target.mkdirs();
        String root = target.getCanonicalPath();
        try (ZipFile zip = new ZipFile(zipFile)) {
            Enumeration<? extends ZipEntry> entries = zip.entries();
            while (entries.hasMoreElements()) {
                ZipEntry entry = entries.nextElement();
                File out = new File(target, entry.getName());
                String canonical = out.getCanonicalPath();
                if (!canonical.equals(root) && !canonical.startsWith(root + File.separator)) {
                    throw new SecurityException("插件包条目越出目标目录：" + entry.getName());
                }
                if (entry.isDirectory()) {
                    out.mkdirs();
                } else {
                    File parent = out.getParentFile();
                    if (parent != null) {
                        parent.mkdirs();
                    }
                    try (InputStream input = zip.getInputStream(entry)) {
                        Files.write(out.toPath(), input.readAllBytes());
                    }
                }
            }
        }
        return target;
    }

    /** 递归删除（不存在则忽略）。 */
    public static void deleteQuietly(File path) {
        if (path == null || !path.exists()) {
            return;
        }
        File[] children = path.listFiles();
        if (children != null) {
            for (File child : children) {
                deleteQuietly(child);
            }
        }
        path.delete();
    }
}

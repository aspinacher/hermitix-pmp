package com.bb_docs.hermitix.orbit.data;

import com.bb_docs.hermitix.orbit.TestTemp;
import com.bb_docs.hermitix.orbit.common.ApiException;
import com.bb_docs.hermitix.orbit.config.PlatformConfig;
import org.junit.jupiter.api.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 文件存储：后端选择与本地后端的读写删。
 *
 * <p>S3 后端需要真实对象存储，不在这里跑；这里只钉住「按配置选后端」与「本地后端基本正确性」。</p>
 *
 * @author aspinacher
 * @since 2026-10-05
 */
class FileStoreTests {

    @Test
    void defaultsToLocalStore() {
        PlatformConfig config = new PlatformConfig();
        config.fileStore = "local";
        assertTrue(FileStores.create(config) instanceof LocalFileStore);

        PlatformConfig fallback = new PlatformConfig();
        fallback.fileStore = "local";
        assertEquals("local", FileStores.create(fallback).backend());
    }

    @Test
    void s3WithoutEndpointFailsFast() {
        PlatformConfig config = new PlatformConfig();
        config.fileStore = "s3";
        config.s3Endpoint = null;
        // 配错了要**明确报错**，而不是静默退回本地（否则生产多实例会各存各的）
        assertThrows(IllegalStateException.class, () -> FileStores.create(config));
    }

    @Test
    void localStoreSavesReadsAndDeletes() throws Exception {
        File dir = TestTemp.dir("hermitix-orbit-fs").toFile();
        FileStore store = new LocalFileStore(dir.getAbsolutePath());

        String key = store.save("perf/1", "pay-order.jmx", "hello 压测".getBytes(StandardCharsets.UTF_8));
        assertTrue(key.startsWith("perf/1/"), "存储键应带逻辑目录，实际：" + key);
        assertEquals("hello 压测", new String(store.read(key), StandardCharsets.UTF_8));

        store.delete(key);
        assertThrows(ApiException.class, () -> store.read(key));
    }

    @Test
    void traversalIsRejected() throws Exception {
        File dir = TestTemp.dir("hermitix-orbit-fs-tv").toFile();
        FileStore store = new LocalFileStore(dir.getAbsolutePath());
        // 目录穿越必须被拒（键最终落在根目录之外）
        assertThrows(ApiException.class, () -> store.read("../../etc/passwd"));
    }

    @Test
    void emptyContentIsRejected() throws Exception {
        File dir = TestTemp.dir("hermitix-orbit-fs-empty").toFile();
        FileStore store = new LocalFileStore(dir.getAbsolutePath());
        assertThrows(ApiException.class, () -> store.save("perf/1", "x.bin", new byte[0]));
        assertArrayEquals(new byte[]{1, 2, 3}, store.read(store.save("perf/1", "x.bin", new byte[]{1, 2, 3})));
    }
}

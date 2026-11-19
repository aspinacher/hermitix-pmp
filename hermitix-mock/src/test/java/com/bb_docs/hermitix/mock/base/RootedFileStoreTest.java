package com.bb_docs.hermitix.mock.server.base;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * RootedFileStore 单测（M01）：读写追加列删存在、UTF-8、父目录自动创建、
 * **路径逃逸拒做**（../ 与绝对路径）——zip-slip 同款判据。
 */
class RootedFileStoreTest {

    @TempDir
    Path tempRoot;

    private RootedFileStore store() {
        return new RootedFileStore(tempRoot.resolve("files"));
    }

    @Test
    void 读写与存在删除() {
        RootedFileStore s = store();
        assertFalse(s.exists("a/b.txt"));
        assertNull(s.read("a/b.txt"));
        assertTrue(s.write("a/b.txt", "内容一"));
        assertTrue(s.exists("a/b.txt"));
        assertEquals("内容一", s.read("a/b.txt"), "UTF-8 中文往返");
        assertTrue(s.write("a/b.txt", "内容二"));
        assertEquals("内容二", s.read("a/b.txt"), "覆盖写");
        assertTrue(s.delete("a/b.txt"));
        assertFalse(s.exists("a/b.txt"));
        assertTrue(s.delete("a/b.txt"), "删不存在的视为成功");
    }

    @Test
    void 追加写() {
        RootedFileStore s = store();
        assertTrue(s.append("log/app.log", "line1\n"));
        assertTrue(s.append("log/app.log", "line2\n"));
        assertEquals("line1\nline2\n", s.read("log/app.log"));
    }

    @Test
    void list目录文件() {
        RootedFileStore s = store();
        assertTrue(s.write("out/20261112.dat", "x"));
        assertTrue(s.write("out/20261113.dat", "y"));
        assertTrue(s.write("out/sub/nested.txt", "z"));   // 子目录不进列表

        List<String> names = s.list("out");
        assertEquals(2, names.size(), "只列常规文件: " + names);
        assertTrue(names.contains("20261112.dat") && names.contains("20261113.dat"));
        assertEquals(List.of(), s.list("no-such-dir"), "目录不存在返回空表");
    }

    @Test
    void 路径逃逸拒做() {
        RootedFileStore s = store();
        assertFalse(s.write("../escape.txt", "x"), ".. 上跳应拒");
        assertFalse(s.write("a/../../escape.txt", "x"), "内嵌 .. 归一后逃逸应拒");
        assertFalse(s.write("C:/abs.txt", "x"), "绝对路径应拒");
        assertNull(s.read("../escape.txt"));
        assertFalse(s.exists("../escape.txt"));
        assertFalse(s.delete("C:/abs.txt"));
        assertEquals(List.of(), s.list(".."));
    }

    @Test
    void null与空路径拒做() {
        RootedFileStore s = store();
        assertFalse(s.write(null, "x"));
        assertFalse(s.write("", "x"));
        assertFalse(s.write("  ", "x"));
        assertNull(s.read(null));
        assertFalse(s.exists(null));
    }
}

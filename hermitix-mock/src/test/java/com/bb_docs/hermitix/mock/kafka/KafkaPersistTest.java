package com.bb_docs.hermitix.mock.server.kafka;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Kafka 消息持久化测试（M03c 收尾）：enablePersist 后 append 落盘，
 * **新实例重放不丢**（重启语义）；null key、坏行容错。
 */
class KafkaPersistTest {

    @TempDir
    Path tempDir;

    @Test
    @DisplayName("append 落盘 → 新实例重放：count/fetch 一致（重启不丢）")
    void persistAndReplay() throws Exception {
        Path dir = tempDir.resolve("persist");
        KafkaMessageStore first = new KafkaMessageStore();
        first.enablePersist(dir);
        first.append("orders", 0, "k1".getBytes(StandardCharsets.UTF_8), "v1".getBytes(StandardCharsets.UTF_8));
        first.append("orders", 0, null, "v2".getBytes(StandardCharsets.UTF_8));

        assertEquals(2, first.count("orders"));
        // 落盘文件存在且 2 行
        Path log = dir.resolve("orders.log");
        assertTrue(Files.exists(log), "应落盘 orders.log");
        assertEquals(2, Files.readAllLines(log, StandardCharsets.UTF_8).size());

        // 新实例（模拟重启）：同目录重放
        KafkaMessageStore second = new KafkaMessageStore();
        second.enablePersist(dir);
        assertEquals(2, second.count("orders"), "重启后应重放 2 条");
        List<KafkaMessageStore.StoredMessage> msgs = second.fetch("orders", 0, 10);
        assertEquals("v1", new String(msgs.get(0).value(), StandardCharsets.UTF_8));
        assertEquals("k1", new String(msgs.get(0).key(), StandardCharsets.UTF_8));
        assertEquals("v2", new String(msgs.get(1).value(), StandardCharsets.UTF_8));
        assertNull(msgs.get(1).key(), "null key 重放后仍 null");
    }

    @Test
    @DisplayName("坏行容错：外部写坏的行跳过，好行照常重放")
    void corruptLineSkipped() throws Exception {
        Path dir = tempDir.resolve("persist2");
        Files.createDirectories(dir);
        Path log = dir.resolve("t1.log");
        var append = new java.nio.file.StandardOpenOption[] {java.nio.file.StandardOpenOption.CREATE, java.nio.file.StandardOpenOption.APPEND};
        Files.writeString(log, "{\"partition\":0,\"keyB64\":null,\"valueB64\":\"aGk=\"}\n", StandardCharsets.UTF_8, append);
        Files.writeString(log, "NOT-JSON-GARBAGE\n", StandardCharsets.UTF_8, append);
        Files.writeString(log, "{\"partition\":0,\"keyB64\":null,\"valueB64\":\"eW8=\"}\n", StandardCharsets.UTF_8, append);

        KafkaMessageStore store = new KafkaMessageStore();
        store.enablePersist(dir);
        assertEquals(2, store.count("t1"), "坏行跳过，好行 2 条");
        List<KafkaMessageStore.StoredMessage> msgs = store.fetch("t1", 0, 10);
        assertEquals("hi", new String(msgs.get(0).value(), StandardCharsets.UTF_8));
        assertEquals("yo", new String(msgs.get(1).value(), StandardCharsets.UTF_8));
    }

    @Test
    @DisplayName("未开启持久化（缺省）：内存态正常，不落盘")
    void defaultInMemory() throws Exception {
        KafkaMessageStore store = new KafkaMessageStore();
        store.append("t2", 0, null, "x".getBytes(StandardCharsets.UTF_8));
        assertEquals(1, store.count("t2"));
        assertFalse(Files.exists(tempDir.resolve("t2.log")), "未开启不应落盘");
    }
}
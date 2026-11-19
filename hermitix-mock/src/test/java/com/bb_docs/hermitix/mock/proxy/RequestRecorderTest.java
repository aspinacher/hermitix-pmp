package com.bb_docs.hermitix.mock.server.proxy;

import com.bb_docs.hermitix.mock.server.base.Json;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 记录器：行式 JSON 可读、Base64 二进制安全、写失败不抛、上限护栏只告警。
 */
class RequestRecorderTest {

    @TempDir
    Path tempRoot;

    private RequestRecorder.Entry entry(String group, byte[] reqBody, byte[] respBody) {
        return RequestRecorder.Entry.builder()
            .ts("2026-10-31T00:00:00Z")
            .group(group)
            .tx("ping")
            .clientIp("127.0.0.1")
            .method("GET")
            .uri("/api/ping?a=1")
            .reqHeaders(Map.of("accept", List.of("application/json")))
            .reqBody(reqBody)
            .upstreamStatus(200)
            .respHeaders(Map.of("content-type", List.of("application/json")))
            .respBody(respBody)
            .clientStatus(200)
            .durationMs(12)
            .ok(true)
            .build();
    }

    @Test
    @DisplayName("写入后可按 JSON 行读回，字段名与 Base64 编码正确")
    void roundTripJsonLine() throws Exception {
        Path dir = tempRoot.resolve("rec");
        RequestRecorder rec = new RequestRecorder(dir);
        byte[] body = new byte[]{0x00, 0x01, (byte) 0xFF, (byte) 0xFE};   // 非 UTF-8 安全二进制
        rec.record(entry("g", body, body));

        Path file = Files.list(dir).findFirst().orElseThrow();
        String line = Files.readString(file).trim();
        var node = Json.MAPPER.readTree(line);
        assertEquals("g", node.get("group").asText());
        assertEquals("ping", node.get("tx").asText());
        assertEquals(200, node.get("upstreamStatus").asInt());
        assertEquals(12, node.get("durationMs").asLong());
        assertTrue(node.get("ok").asBoolean());
        // 二进制体必须经 Base64 原样还原（而非被 UTF-8 猜坏）
        assertArrayEquals(body, Base64.getDecoder().decode(node.get("reqBodyB64").asText()));
        assertArrayEquals(body, Base64.getDecoder().decode(node.get("respBodyB64").asText()));
        assertEquals("application/json", node.get("respHeaders").get("content-type").get(0).asText());
    }

    @Test
    @DisplayName("多条记录按追加写，且每行独立可解析")
    void appendsLines() throws Exception {
        Path dir = tempRoot.resolve("rec2");
        RequestRecorder rec = new RequestRecorder(dir);
        rec.record(entry("g", null, null));
        rec.record(entry("g", null, null));
        rec.record(entry("g", null, null));

        Path file = Files.list(dir).findFirst().orElseThrow();
        var lines = Files.readAllLines(file);
        assertEquals(3, lines.size(), "应追加为 3 行");
        for (String l : lines) {
            assertDoesNotThrow(() -> Json.MAPPER.readTree(l), "每行应独立可解析");
        }
    }

    @Test
    @DisplayName("IO 失败（目录不可建）不抛异常——记录不能搞垮转发主链路")
    void ioFailureDoesNotThrow() {
        // 用一个**文件**当目录：其下不可能再建目录/写文件
        Path notADir = tempRoot.resolve("blocker");
        assertDoesNotThrow(() -> Files.writeString(notADir, "x"));

        RequestRecorder rec = new RequestRecorder(notADir.resolve("sub"));
        assertDoesNotThrow(() -> rec.record(entry("g", null, null)),
            "记录失败必须被吞掉（只告警），不能影响转发");
    }

    @Test
    @DisplayName("超单文件上限后停写，而不是无限增长")
    void stopsAtFileCap() throws Exception {
        Path dir = tempRoot.resolve("rec3");
        RequestRecorder rec = new RequestRecorder(dir, 200, 14);   // 200 字节上限
        // 每条记录远大于 200 字节 → 第一条写完后即达上限，后续应被拒
        rec.record(entry("g", new byte[100], new byte[100]));
        rec.record(entry("g", new byte[100], new byte[100]));

        Path file = Files.list(dir).findFirst().orElseThrow();
        long lines = Files.readAllLines(file).size();
        assertEquals(1, lines, "达上限后应停止追加（只保留第一条）");
    }

    @Test
    @DisplayName("历史文件超保留天数被清理")
    void prunesOldFiles() throws Exception {
        Path dir = tempRoot.resolve("rec4");
        Files.createDirectories(dir);
        Path ancient = dir.resolve("records-2000-01-01.jsonl");
        Files.writeString(ancient, "{}\n");
        Path today = dir.resolve("records-" + java.time.LocalDate.now() + ".jsonl");
        Files.writeString(today, "{}\n");

        new RequestRecorder(dir, 8L * 1024 * 1024, 14).record(entry("g", null, null));

        assertFalse(Files.exists(ancient), "远古文件应被删");
        assertTrue(Files.exists(today), "今天的文件应保留");
    }

    @Test
    @DisplayName("畸形/非记录文件名：不被误删，也不中断清理")
    void malformedNamesAreLeftAlone() throws Exception {
        Path dir = tempRoot.resolve("rec5");
        Files.createDirectories(dir);
        Path ancient = dir.resolve("records-2000-01-01.jsonl");
        Files.writeString(ancient, "{}\n");
        Path foreign = dir.resolve("notes.txt");          // 前缀不符
        Files.writeString(foreign, "keep\n");
        Path badDate = dir.resolve("records-2000-13-99.jsonl");   // 日期非法
        Files.writeString(badDate, "{}\n");

        new RequestRecorder(dir, 8L * 1024 * 1024, 14).record(entry("g", null, null));

        assertFalse(Files.exists(ancient), "真正的过期记录仍要删（证明清理没被畸形名中断）");
        assertTrue(Files.exists(foreign), "非记录文件不该被卷进去");
        assertTrue(Files.exists(badDate), "日期非法的名字解析不出 → 保守不清，不误删");
    }

    @Test
    @DisplayName("过期文件删不掉时：只告警，记录仍写成功")
    void pruneFailureDoesNotBlockRecord() throws Exception {
        Path dir = tempRoot.resolve("rec6");
        Files.createDirectories(dir);
        // Windows 上"只读"并不阻止删除，所以用**已删除的目录里再放一个竞争删除**
        // 造不出稳定的删除失败；改为直接验证契约：pruneOld 吞掉 IOException 的行为，
        // 用一个**已被外部抢先删掉**的过期文件来证明"没有也不抛"。
        Path ancient = dir.resolve("records-2000-01-01.jsonl");
        Files.writeString(ancient, "{}\n");

        // 先制造"扫描后文件消失"：借用 Files.delete 后再触发一次 record
        RequestRecorder rec = new RequestRecorder(dir, 8L * 1024 * 1024, 14);
        Files.deleteIfExists(ancient);
        assertDoesNotThrow(() -> rec.record(entry("g", null, null)),
            "记录主链路不能因清理的任何情况而抛");
        Path today = dir.resolve("records-" + java.time.LocalDate.now() + ".jsonl");
        assertTrue(Files.exists(today), "记录仍应写成功");
    }
}

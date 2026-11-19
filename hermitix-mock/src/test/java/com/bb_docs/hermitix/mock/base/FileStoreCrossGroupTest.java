package com.bb_docs.hermitix.mock.server.base;

import com.bb_docs.hermitix.mock.server.contract.AbstractRequestContext;
import com.bb_docs.hermitix.mock.server.contract.AbstractResponseContext;
import com.bb_docs.hermitix.mock.server.contract.RequestContext;
import com.bb_docs.hermitix.mock.server.contract.ResponseContext;
import groovy.lang.GroovyClassLoader;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 文件存取集成测试（M01 黄金路径）：真实 Groovy 编译执行——JOB 交易用
 * {@code request.files} 产出对账文件（典型组合：调度 + 脚本文件 API）；
 * 并钉住「文件空间进程内共享」（A 组写、B 组读——对账文件跨组流转）。
 */
class FileStoreCrossGroupTest {

    /** 简化请求上下文（test-only）。 */
    private static RequestContext request() {
        return new AbstractRequestContext(new byte[0], "127.0.0.1") {
            @Override
            public String getProtocol() {
                return "job";
            }

            @Override
            public java.util.Map<String, java.util.List<String>> getHeaders() {
                return java.util.Map.of();
            }
        };
    }

    private static ResponseContext response() {
        return new AbstractResponseContext() { };
    }

    @Test
    void job交易脚本产出对账文件(@TempDir Path dir) throws Exception {
        Files.writeString(dir.resolve("gen.groovy"), """
            void execute(request, response) {
                def date = "20261112"
                def content = "对账文件|商户=001|金额=1500.00\\n"
                request.files.write("recon/" + date + ".dat", content)
                response.setPayloadText(request.files.exists("recon/" + date + ".dat") ? "written" : "failed")
            }
            """);
        Group group = new Group("g", new GroovyClassLoader(), dir);
        group.setFileStore(new RootedFileStore(dir.resolve("files")));

        ResponseContext resp = response();
        new Transaction(group, "gen", dir, "gen.groovy", "execute",
            null, null, null, null, null).execute(request(), resp);

        assertEquals("written", new String(resp.getResponseBytes(), StandardCharsets.UTF_8));
        // 从 store 侧核对落盘内容
        assertEquals("对账文件|商户=001|金额=1500.00\n", group.fileStore().read("recon/20261112.dat"));
    }

    @Test
    void 文件空间进程内共享_跨组流转(@TempDir Path dir) throws Exception {
        Files.writeString(dir.resolve("write.groovy"), """
            void execute(request, response) {
                request.files.write("shared/queue.dat", "record-1\\n")
                response.setPayloadText("ok")
            }
            """);
        Files.writeString(dir.resolve("consume.groovy"), """
            void execute(request, response) {
                def content = request.files.read("shared/queue.dat")
                request.files.delete("shared/queue.dat")
                response.setPayloadText(content == null ? "empty" : content.trim())
            }
            """);

        RootedFileStore shared = new RootedFileStore(dir.resolve("files"));
        // 两个不同的组（各自 ClassLoader/目录）——引用同一进程级 FileStore
        Group producer = new Group("producer", new GroovyClassLoader(), dir);
        producer.setFileStore(shared);
        Group consumer = new Group("consumer", new GroovyClassLoader(), dir);
        consumer.setFileStore(shared);

        new Transaction(producer, "write", dir, "write.groovy", "execute",
            null, null, null, null, null).execute(request(), response());
        ResponseContext resp = response();
        new Transaction(consumer, "consume", dir, "consume.groovy", "execute",
            null, null, null, null, null).execute(request(), resp);

        assertEquals("record-1", new String(resp.getResponseBytes(), StandardCharsets.UTF_8),
            "B 组应读到 A 组写的内容（进程内共享）");
        assertFalse(shared.exists("shared/queue.dat"), "消费后已删除");
    }

    @Test
    void 逃逸路径在脚本侧同样被拒(@TempDir Path dir) throws Exception {
        Files.writeString(dir.resolve("evil.groovy"), """
            void execute(request, response) {
                def ok = request.files.write("../../evil.txt", "x")
                response.setPayloadText(ok ? "escaped" : "blocked")
            }
            """);
        Group group = new Group("g", new GroovyClassLoader(), dir);
        group.setFileStore(new RootedFileStore(dir.resolve("files")));

        ResponseContext resp = response();
        new Transaction(group, "evil", dir, "evil.groovy", "execute",
            null, null, null, null, null).execute(request(), resp);

        assertEquals("blocked", new String(resp.getResponseBytes(), StandardCharsets.UTF_8),
            "脚本侧 .. 逃逸应被拒（返回 false）");
    }
}

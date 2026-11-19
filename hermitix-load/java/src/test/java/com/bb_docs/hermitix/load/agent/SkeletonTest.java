package com.bb_docs.hermitix.load.agent;

import com.bb_docs.hermitix.load.json.Json;
import com.bb_docs.hermitix.load.params.Loader;
import com.bb_docs.hermitix.load.tdm.Client;

import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

import com.sun.net.httpserver.HttpServer;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * 接线层探针：Loader 的 TDM 分支是否真的被走到。
 */
class SkeletonTest {

    @Test
    void loaderTdmChannelReachesRepo() throws Exception {
        // 真起一个 TDM 服务端,看 Loader.slot("tdm.x") 走的是网络
        HttpServer srv = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        final int[] calls = {0};
        srv.createContext("/api/data/acquire", ex -> {
            calls[0]++;
            byte[] b = ("{\"records\":[{\"values\":{\"phone\":\"138\"}}],"
                    + "\"leaseId\":\"L1\"}").getBytes(StandardCharsets.UTF_8);
            ex.getResponseHeaders().add("Content-Type", "application/json");
            ex.sendResponseHeaders(200, b.length);
            try (OutputStream os = ex.getResponseBody()) {
                os.write(b);
            }
        });
        srv.start();
        try {
            Loader loader = new Loader(java.nio.file.Path.of("."), List.of());
            TdmRepo repo = new TdmRepo();
            repo.bind("x", "http://127.0.0.1:" + srv.getAddress().getPort(),
                    "sp", "", 3000, java.nio.file.Path.of("."), null);
            loader.setTdm(new Loader.TdmSource() {
                @Override
                public Map<String, String> acquire(int userId, String set) {
                    // Loader 传进来的 set 已是去掉前缀的部分
                    return repo.acquire(userId, set);
                }

                @Override
                public void release(int userId, String set) {
                    repo.release(userId, set);
                }
            });

            String v = loader.slot(1, "tdm.x", null);
            assertEquals("138", v, "TDM 分支应取到 phone 字段(排序后第一个)");
            assertEquals(1, calls[0], "应真的走了网络");
        } finally {
            srv.stop(0);
        }
    }
}
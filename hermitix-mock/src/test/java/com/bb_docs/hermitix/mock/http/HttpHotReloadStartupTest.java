package com.bb_docs.hermitix.mock.server.http;

import com.bb_docs.hermitix.mock.server.engine.http.HttpGroovyScriptEngine;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.net.ServerSocket;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;
import com.bb_docs.hermitix.mock.server.testing.TestFixtures;

/**
 * HTTP 挡板装配链的守卫：**热加载调度器必须真的跑起来**。
 *
 * <p>为什么单独立类：2026-11-01 用 jar 手工起 httpServer 时，日志显示首扫完成、
 * 路由注册成功，但**此后 45 秒（9 个扫描周期）再无任何扫描**、也没有
 * 「Groovy 脚本热加载已启动」那一行。同样手法在 ProxyGroovyScriptEngine 上
 * （{@code HrProbe}）却完全正常，说明问题在 **HTTP 装配路径**，不在引擎。
 *
 * <p>这条测试把「start() 之后 isHotReloadStarted() 必须为 true」钉住——
 * 它退化时代价极大：**交易组/脚本改了不生效、且无任何报错提示**，
 * 排查时会先怀疑脚本与热加载机制，方向全错。
 */
class HttpHotReloadStartupTest {

    @TempDir
    Path tempRoot;

    @Test
    @DisplayName("真起 HTTP bootstrap：热加载调度器必须已启动（否则改脚本不生效且无提示）")
    void httpBootstrapStartsHotReload() throws Exception {
        Path root = tempRoot.resolve("scripts").resolve("httpServer");
        Files.createDirectories(root);

        System.setProperty("hermitix.httpServer.scriptDir", root.toString());
        try {
            int port = TestFixtures.freePort();
            HttpServerStarter starter = new HttpServerStarter(port);
            starter.start();
            try {
                HttpGroovyScriptEngine engine = (HttpGroovyScriptEngine) starter.scriptEngine();
                // 给装配线程一点时间（start() 是异步拉起 bootstrap 的）
                long end = System.currentTimeMillis() + 10000;
                while (System.currentTimeMillis() < end && !engine.isHotReloadStarted()) {
                    Thread.sleep(100);
                }
                assertTrue(engine.isHotReloadStarted(),
                    "HTTP 装配后热加载必须已启动——否则交易组变更永不生效，且没有任何报错提示");
            } finally {
                starter.stop();
            }
        } finally {
            System.clearProperty("hermitix.httpServer.scriptDir");
        }
    }
}
package com.bb_docs.hermitix.mock.server.http.engine;

import com.bb_docs.hermitix.mock.server.contract.RequestContext;
import com.bb_docs.hermitix.mock.server.base.MatchResult;
import com.bb_docs.hermitix.mock.server.contract.ResponseContext;
import com.bb_docs.hermitix.mock.server.http.HttpRequestContext;
import com.bb_docs.hermitix.mock.server.http.HttpResponseContext;
import com.bb_docs.hermitix.mock.server.engine.http.HttpGroovyScriptEngine;
import io.netty.handler.codec.http.HttpMethod;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;

import static org.junit.jupiter.api.Assertions.*;

/**
 * HttpGroovyScriptEngine 组隔离单元测试（Zip 包模式）。
 * 验证：
 * 1. groupA/ping 编译并执行成功（可访问组私有 jar 类 OnlyInA、共享类 SharedHelper）
 * 2. groupB/ping 编译并执行成功（可访问组私有 SharedHelper 实现）
 * 3. groupB/leak 隔离失败（无法解析 com.demo.OnlyInA —— groupA 的私有类不应泄露到 groupB）
 * 4. groupA 与 groupB 路由均正确注册
 */
class HttpGroovyScriptEngineIsolationTest {

    @TempDir
    Path tempRoot;

    private Path scriptRootDir;
    private HttpGroovyScriptEngine engine;

    @BeforeEach
    void setUp() throws IOException {
        // 创建测试目录结构
        scriptRootDir = tempRoot.resolve("scripts").resolve("httpServer");
        Files.createDirectories(scriptRootDir);

        // 复制项目中已存在的 zip 包到测试目录
        copyProjectZips();

        // 初始化引擎
        engine = new HttpGroovyScriptEngine(scriptRootDir.toString());
        engine.setHotReloadEnabled(false); // 单元测试关闭热加载
        engine.scanAll(); // 手动扫描注册路由
    }

    /** 复制项目已存在的 zip 包到测试目录。 */
    private void copyProjectZips() throws IOException {
        Path projectScriptsDir = Path.of("scripts/httpServer").toAbsolutePath();
        Files.copy(projectScriptsDir.resolve("groupA.zip"), scriptRootDir.resolve("groupA.zip"));
        Files.copy(projectScriptsDir.resolve("groupB.zip"), scriptRootDir.resolve("groupB.zip"));
        Files.copy(projectScriptsDir.resolve("_common.zip"), scriptRootDir.resolve("_common.zip"));
    }

    @AfterEach
    void tearDown() {
        if (engine != null) {
            engine.close(); // 关闭类加载器，释放 jar 文件句柄，避免 Windows 锁定无法删除临时目录
        }
    }

    @Test
    void testGroupA_Ping_ExecutesSuccessfully() {
        // 验证路由已注册
        MatchResult match = engine.matchTransaction("/api/groupA/ping", "GET");
        assertNotNull(match, "groupA/ping route should be registered");
        assertEquals("groupA", match.transaction().getGroup());
        assertEquals("ping", match.transaction().getName());

        // 执行交易 - 使用接口类型
        RequestContext request = new HttpRequestContext(
            "/api/groupA/ping", HttpMethod.GET, Collections.emptyMap(), Collections.emptyMap(),
            new byte[0], Collections.emptyMap(), "127.0.0.1"
        );
        ResponseContext response = new HttpResponseContext();

        assertDoesNotThrow(() -> match.transaction().execute(request, response),
            "groupA/ping should execute successfully with access to both SharedHelper and OnlyInA");

        assertEquals(200, response.getStatusCode());
        String body = response.getBody();
        assertNotNull(body);
        assertTrue(body.contains("groupA"), "Response should contain groupA marker");
        assertTrue(body.contains("GROUP_A"), "Should access SharedHelper from groupA private jar");
        assertTrue(body.contains("ONLY_IN_A"), "Should access OnlyInA from groupA private jar");
    }

    @Test
    void testGroupB_Ping_ExecutesSuccessfully() {
        // 验证路由已注册
        MatchResult match = engine.matchTransaction("/api/groupB/ping", "GET");
        assertNotNull(match, "groupB/ping route should be registered");
        assertEquals("groupB", match.transaction().getGroup());
        assertEquals("ping", match.transaction().getName());

        // 执行交易 - 使用接口类型
        RequestContext request = new HttpRequestContext(
            "/api/groupB/ping", HttpMethod.GET, Collections.emptyMap(), Collections.emptyMap(),
            new byte[0], Collections.emptyMap(), "127.0.0.1"
        );
        ResponseContext response = new HttpResponseContext();

        assertDoesNotThrow(() -> match.transaction().execute(request, response),
            "groupB/ping should execute successfully with access to SharedHelper (groupB version)");

        assertEquals(200, response.getStatusCode());
        String body = response.getBody();
        assertNotNull(body);
        assertTrue(body.contains("groupB"), "Response should contain groupB marker");
        assertTrue(body.contains("GROUP_B"), "Should access SharedHelper from groupB private jar");
    }

    @Test
    void testGroupB_Leak_FailsIsolation() {
        // 验证路由已注册（路由注册不应失败，失败应在编译/执行时）
        MatchResult match = engine.matchTransaction("/api/groupB/leak", "GET");
        assertNotNull(match, "groupB/leak route should be registered (registration doesn't compile)");
        assertEquals("groupB", match.transaction().getGroup());
        assertEquals("leak", match.transaction().getName());

        // 执行交易 - 应该失败，因为 OnlyInA 不在 groupB 的类路径中
        RequestContext request = new HttpRequestContext(
            "/api/groupB/leak", HttpMethod.GET, Collections.emptyMap(), Collections.emptyMap(),
            new byte[0], Collections.emptyMap(), "127.0.0.1"
        );
        ResponseContext response = new HttpResponseContext();

        Exception exception = assertThrows(Exception.class, () -> match.transaction().execute(request, response),
            "groupB/leak should fail - OnlyInA from groupA should not be visible to groupB");

        // 验证失败原因是类找不到
        String errorMessage = exception.getMessage();
        assertNotNull(errorMessage);
        // 可能是 ClassNotFoundException、NoClassDefFoundError 或编译错误
        assertTrue(errorMessage.contains("OnlyInA") || errorMessage.contains("ClassNotFound")
                || errorMessage.contains("NoClassDefFound") || errorMessage.contains("unable to resolve class"),
            "Error should indicate OnlyInA class not found: " + errorMessage);
    }

    @Test
    void testRoutesRegisteredCorrectly() {
        // 验证所有预期路由都已注册
        var groupAPing = engine.matchTransaction("/api/groupA/ping", "GET");
        var groupBPing = engine.matchTransaction("/api/groupB/ping", "GET");
        var groupBLeak = engine.matchTransaction("/api/groupB/leak", "GET");

        assertNotNull(groupAPing, "Route /api/groupA/ping should be registered");
        assertNotNull(groupBPing, "Route /api/groupB/ping should be registered");
        assertNotNull(groupBLeak, "Route /api/groupB/leak should be registered");

        // 验证组别正确
        assertEquals("groupA", groupAPing.transaction().getGroup());
        assertEquals("groupB", groupBPing.transaction().getGroup());
        assertEquals("groupB", groupBLeak.transaction().getGroup());
    }
}

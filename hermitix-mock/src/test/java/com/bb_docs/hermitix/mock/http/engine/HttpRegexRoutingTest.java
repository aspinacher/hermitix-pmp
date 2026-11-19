package com.bb_docs.hermitix.mock.server.http.engine;

import com.bb_docs.hermitix.mock.server.engine.http.HttpGroovyScriptEngine;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

/**
 * HTTP 正则路由单元测试：
 * 不依赖脚本编译，直接构造 HttpTransaction 验证路径识别与匹配。
 *
 * <p>覆盖：模板 {param}、显式正则（^/$）、自动识别正则（\d、|、量词）、命名捕获组提取。
 */
class HttpRegexRoutingTest {

    /** 直接实例化引擎以获取构造 HttpTransaction 所需的 Group。 */
    private static HttpGroovyScriptEngine.HttpTransaction newTx(String path) {
        try {
            HttpGroovyScriptEngine engine = new HttpGroovyScriptEngine(
                java.nio.file.Files.createTempDirectory("regex-test").toString());
            engine.setHotReloadEnabled(false);
            // 通过反射调用包内可见构造器（测试同包无需反射，但 Group 需从引擎创建）
            var group = new com.bb_docs.hermitix.mock.server.base.Group(
                "test", new groovy.lang.GroovyClassLoader(), Path.of("."));
            return new HttpGroovyScriptEngine.HttpTransaction(
                group, "tx", "GET", path, Path.of("."), "main.groovy", null, null, null, null, null);
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
    }

    @Test
    @DisplayName("模板路径：{param} 匹配单段并提取参数")
    void template_matchingAndParams() {
        var tx = newTx("/api/users/{id}");
        assertFalse(HttpGroovyScriptEngine.HttpTransaction.isRegexPath("/api/users/{id}"),
            "纯模板不应识别为正则");

        var params = tx.extractPathParams("/api/users/42");
        assertNotNull(params);
        assertEquals("42", params.get("id"));

        // 模板不匹配多段与不匹配的路径
        assertNull(tx.extractPathParams("/api/users/42/posts"));
        assertNull(tx.extractPathParams("/api/orders/42"));
    }

    @Test
    @DisplayName("显式正则：^ 开头全量正则")
    void explicitRegex_caret() {
        var tx = newTx("^/api/v(?<ver>\\d+)/users$");
        assertTrue(HttpGroovyScriptEngine.HttpTransaction.isRegexPath("^/api/v(?<ver>\\d+)/users$"));

        var params = tx.extractPathParams("/api/v2/users");
        assertNotNull(params);
        assertEquals("2", params.get("ver"), "命名捕获组应提取为 pathParam");
        assertNull(tx.extractPathParams("/api/vx/users"));
    }

    @Test
    @DisplayName("自动识别正则：\\d+ 无需 ^/$ 前后缀")
    void autoRegex_digitClass() {
        assertTrue(HttpGroovyScriptEngine.HttpTransaction.isRegexPath("/api/items/\\d+"),
            "含 \\d 应识别为正则");

        var tx = newTx("/api/items/\\d+");
        var params = tx.extractPathParams("/api/items/12345");
        assertNotNull(params, "\\d+ 应匹配纯数字");
        assertNull(tx.extractPathParams("/api/items/abc"));
    }

    @Test
    @DisplayName("自动识别正则：交替 | 与量词 {2,3}")
    void autoRegex_alternationAndQuantifier() {
        assertTrue(HttpGroovyScriptEngine.HttpTransaction.isRegexPath("/api/(foo|bar)"),
            "含 | 应识别为正则");
        assertTrue(HttpGroovyScriptEngine.HttpTransaction.isRegexPath("/api/code/[a-z]{2,3}"),
            "量词 {2,3} 非模板参数应识别为正则");

        var alternation = newTx("/api/(foo|bar)/report");
        assertNotNull(alternation.extractPathParams("/api/foo/report"));
        assertNotNull(alternation.extractPathParams("/api/bar/report"));
        assertNull(alternation.extractPathParams("/api/baz/report"));

        var quantifier = newTx("/api/code/[a-z]{2,3}");
        assertNotNull(quantifier.extractPathParams("/api/code/ab"));
        assertNotNull(quantifier.extractPathParams("/api/code/abc"));
        assertNull(quantifier.extractPathParams("/api/code/a"));
    }

    @Test
    @DisplayName("未加锚点的正则自动补全 ^$")
    void autoAnchor() {
        // 未写 ^：如 /api/items/\d+，内部应补全为 ^...$
        var tx = newTx("/api/\\d{3}");
        assertNotNull(tx.extractPathParams("/api/123"));
        // 补全后是全匹配，不应匹配超长输入
        assertNull(tx.extractPathParams("/api/1234"));
    }

    @Test
    @DisplayName("模板参数名含下划线：不因 Java 命名组限制而编译失败（{order_id}）")
    void templateParamWithUnderscore() {
        // 此前模板用命名组 (?<order_id>...) —— Java 组名不允许下划线 ⇒ PatternSyntaxException
        // ⇒ 路由静默不注册（该路径恒 404）。改用匿名组后应正常。
        var tx = newTx("/orders/{order_id}");
        var params = tx.extractPathParams("/orders/AB-123");
        assertNotNull(params, "含下划线的参数名应可用");
        assertEquals("AB-123", params.get("order_id"));
        assertNull(tx.extractPathParams("/orders/"));
    }

    @Test
    @DisplayName("普通静态路径不误判为正则")
    void staticPath_notRegex() {
        assertFalse(HttpGroovyScriptEngine.HttpTransaction.isRegexPath("/api/health"));
        assertFalse(HttpGroovyScriptEngine.HttpTransaction.isRegexPath("/api/users/{id}/orders/{oid}"),
            "多模板参数仍是模板模式");

        var tx = newTx("/api/health");
        assertNotNull(tx.extractPathParams("/api/health"));
        assertNull(tx.extractPathParams("/api/health/extra"));
    }

    @Test
    @DisplayName("模板路径的字面元字符被转义：/api/file.txt 不匹配 /api/fileXtxt（不过匹配）")
    void templateLiteralMetacharsEscaped() {
        assertFalse(HttpGroovyScriptEngine.HttpTransaction.isRegexPath("/api/file.txt"),
            "'.' 不在元字符列表 ⇒ 视为模板");
        var tx = newTx("/api/file.txt");
        assertNotNull(tx.extractPathParams("/api/file.txt"), "字面路径应命中");
        assertNull(tx.extractPathParams("/api/fileXtxt"), "字面 '.' 不应被当成通配");
    }

    @Test
    @DisplayName("模板与参数混排的字面被转义：/v1.0/{id}")
    void templateWithDotAndParam() {
        var tx = newTx("/v1.0/users/{id}");
        assertNotNull(tx.extractPathParams("/v1.0/users/42"));
        assertNull(tx.extractPathParams("/v1X0/users/42"), "路径里的 '.' 应为字面");
        assertEquals("42", tx.extractPathParams("/v1.0/users/42").get("id"));
    }

    @Test
    @DisplayName("正则命名组与模板混合：模板优先级不被破坏")
    void mixedTemplateStillWorks() {
        // 已有样例场景：/api/groupA/ping 之类纯模板
        var tx = newTx("/api/groupA/ping");
        assertNotNull(tx.extractPathParams("/api/groupA/ping"));
    }
}

package com.bb_docs.hermitix.mock.server.tools;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.net.JarURLConnection;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Path;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 「模拟下游库」组 lib/ 自带驱动口径的机制级回归（P2 评估固化，见《13-脚本工具库》§2.2）。
 *
 * <p>生产 fat jar 不自带任何 JDBC 驱动（h2 已降 test scope）：交易组把驱动 jar 放**组 lib/**，
 * 由 {@link DbFactory#at(String, String)} 经**组类加载器**装载，再以 DriverShim 挂进
 * DriverManager——组加载器在应用加载器之下，直接注册会被 DriverManager 的调用方可见性
 * 校验判不可见，shim 是应用加载器自己的类所以可见。HikariCP 建池时先查 DriverManager
 * 注册表（shim 在此命中），查不到才逐级试 TCCL / HikariConfig 加载器。
 *
 * <p>本测试构造与生产同构的类加载拓扑：h2 jar 从测试类路径定位后作为「组 lib/」唯一成员、
 * 父加载器取**平台加载器**（先断言它确实看不见 h2，证明驱动只能经组加载器获取）。
 */
class DbFactoryGroupLibTest {

    /** 从测试类路径定位 h2 jar（生产等价物：交易组 lib/ 里的驱动 jar）。 */
    private static Path h2JarOnTestClasspath() throws Exception {
        URL url = DbFactoryGroupLibTest.class.getResource("/org/h2/Driver.class");
        assertNotNull(url, "h2 应在测试类路径（test scope 依赖）");
        JarURLConnection conn = (JarURLConnection) url.openConnection();
        return Path.of(conn.getJarFileURL().toURI());
    }

    @Test
    @DisplayName("组 lib/ 驱动：隔离类加载器 + DriverShim → tools.db.at(url, driverClass) 全链可用")
    void groupLibDriverLoadsAndServes() throws Exception {
        ClassLoader platform = ClassLoader.getPlatformClassLoader();
        // 前置断言：平台加载器看不见 h2——下面的驱动只能来自「组 lib/」
        assertThrows(ClassNotFoundException.class,
                () -> Class.forName("org.h2.Driver", true, platform));

        ClassLoader groupLoader = new URLClassLoader(
                new URL[]{h2JarOnTestClasspath().toUri().toURL()}, platform);
        DbFactory factory = new DbFactory(groupLoader);
        try {
            String url = "jdbc:h2:mem:grouplib_" + UUID.randomUUID().toString().replace("-", "")
                    + ";DB_CLOSE_DELAY=-1";
            Db db = factory.at(url, "org.h2.Driver");
            assertTrue(db.ping(), "经组类加载器装载的驱动应可建池连通");
            db.execute("create table t (id identity primary key, v varchar(16))");
            assertEquals(1, db.update("insert into t (v) values (?)", "ok"));
            assertEquals("ok", db.queryValue("select v from t"));
            assertEquals(1, factory.poolCount(), "同 URL+驱动应复用池");
        } finally {
            factory.close();
        }
    }
}

package com.bb_docs.hermitix;

import com.bb_docs.hermitix.mock.server.config.ConfigLoader;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 版本号三处一致（{@link PlatformVersion} 注释所称的一致性守卫）：
 * {@code pom.xml} 的 {@code <version>} · {@code application.yaml} 的 {@code hermitix.common.version}
 * · {@link PlatformVersion#VALUE}。改版本必须同时改这三处，漏一处即失败。
 */
class VersionConsistencyTest {

    @Test
    @DisplayName("pom / application.yaml / PlatformVersion.VALUE 三处版本一致")
    void versionConsistent() throws Exception {
        // pom 的项目版本在**首个** <version>（本仓库无父 pom）
        String pom = Files.readString(Path.of("pom.xml"));
        Matcher m = Pattern.compile("<version>([^<]+)</version>").matcher(pom);
        assertTrue(m.find(), "pom.xml 应含 <version>");
        assertEquals(m.group(1).trim(), PlatformVersion.VALUE, "pom 版本应与 PlatformVersion.VALUE 一致");

        String yamlVersion = new ConfigLoader("httpServer").getString("hermitix.common.version", "?");
        assertEquals(PlatformVersion.VALUE, yamlVersion,
            "application.yaml 的 hermitix.common.version 应与 PlatformVersion.VALUE 一致");

        assertEquals("hermitix-" + PlatformVersion.VALUE + ".jar", PlatformVersion.JAR_NAME);
    }
}

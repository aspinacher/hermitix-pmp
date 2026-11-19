package com.bb_docs.hermitix;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 入口参数解析：{@code --mode=} 取值；无 {@code --mode}/{@code --help}/{@code -h}/未知 ⇒ null
 * （主流程据此打印用法并退出）。
 *
 * <p>入口类整体（{@code main}/启动/钩子）只能由端到端冒烟覆盖，但参数解析是纯函数，值得单测。
 */
class HermitixApplicationTest {

    @Test
    @DisplayName("解析 --mode=：取等号后整段，可在任意位置；多个取首个")
    void parseModeExtracts() {
        assertEquals("httpServer", HermitixApplication.parseMode(new String[]{"--mode=httpServer"}));
        assertEquals("tcpServer", HermitixApplication.parseMode(
            new String[]{"junk", "--mode=tcpServer", "x"}), "前面的无关参数不影响");
        assertEquals("mqServer", HermitixApplication.parseMode(
            new String[]{"--mode=mqServer", "--mode=ignored"}), "取首个 --mode=");
    }

    @Test
    @DisplayName("无 --mode / --help / -h / 未知 ⇒ null")
    void parseModeNull() {
        assertNull(HermitixApplication.parseMode(new String[]{}), "无参");
        assertNull(HermitixApplication.parseMode(new String[]{"--other"}), "无关参数");
        assertNull(HermitixApplication.parseMode(new String[]{"--help"}));
        assertNull(HermitixApplication.parseMode(new String[]{"-h"}));
    }

    @Test
    @DisplayName("MODES 与 switch 分支一一对应：usage/报错文案不会再与 switch 漂移")
    void modesMatchSwitchBranches() {
        // 这两处曾是三份独立清单（switch / 未知模式报错 / printUsage），加新模式漏改一处
        // 就会出现「usage 里列着却报未知模式」的怪象，而 check_new_protocol 只查 switch、
        // 测试只覆盖 parseMode——另两份没人守。现已收敛为 MODES 单一来源，
        // 本测试守住"MODES 里每个模式在 switch 里都有分支"这条不变式。
        var switchSrc = readSwitchSource();
        for (String mode : HermitixApplication.MODES) {
            assertTrue(switchSrc.contains("case \"" + mode + "\""),
                "MODES 里的 " + mode + " 在 switch 里没有对应分支——新模式加了 MODES 却漏了 case？");
        }
        assertEquals(9, HermitixApplication.MODES.size(),
            "模式数变了请同步更新本断言与各 application-<mode>.yaml、docs、check_new_protocol");
    }

    @Test
    @DisplayName("每个 MODES 模式都有 usage 描述（不会出现只有名字没说明的行）")
    void everyModeHasDescription() {
        for (String mode : HermitixApplication.MODES) {
            assertTrue(HermitixApplication.MODE_DESC.containsKey(mode)
                    && !HermitixApplication.MODE_DESC.get(mode).isBlank(),
                "MODES 里的 " + mode + " 缺 usage 描述");
        }
        // 反向：描述表里不该有多余键（加了模式没登记进 MODES 时它不会出现在 usage）
        for (String key : HermitixApplication.MODE_DESC.keySet()) {
            assertTrue(HermitixApplication.MODES.contains(key),
                "MODE_DESC 里的 " + key + " 不在 MODES 中——usage 永远不会显示它");
        }
    }

    private static String readSwitchSource() {
        var f = java.nio.file.Path.of("src/main/java/com/bb_docs/hermitix/HermitixApplication.java");
        try {
            return java.nio.file.Files.readString(f);
        } catch (Exception e) {
            throw new IllegalStateException("读不到入口源码: " + f, e);
        }
    }
}

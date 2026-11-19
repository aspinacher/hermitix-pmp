package com.bb_docs.hermitix.orbit.notification;

import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 通知渠道公共小工具（{@link ChannelSupport}）：开关归一化、config 的 **JSON → 掩码对象**、
 * 敏感键递归掩码、对象序列化。
 *
 * <p>掩码是**安全边界**（渠道密钥不能回显给前端），故把「哪些键算敏感」与「脏数据不报错」钉住。</p>
 *
 * @author aspinacher
 * @since 2026-10-14
 */
class ChannelSupportTests {

    @Test
    void enabledNormalizesBooleanAndZeroOne() {
        assertTrue(ChannelSupport.enabled(true));
        assertFalse(ChannelSupport.enabled(false));
        assertTrue(ChannelSupport.enabled(1));
        assertFalse(ChannelSupport.enabled(0));
        assertFalse(ChannelSupport.enabled(null));
        // 字符串 "1" 不算开启（库列是 0/1 或布尔）
        assertFalse(ChannelSupport.enabled("1"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void maskConfigParsesJsonAndHidesSecrets() {
        Map<String, Object> masked =
                (Map<String, Object>) ChannelSupport.maskConfig("{\"webhook\":\"https://x\",\"secret\":\"s3cr3t\"}");
        assertEquals("https://x", masked.get("webhook"));
        assertEquals("******", masked.get("secret"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void maskConfigDegradesOnEmptyOrDirtyData() {
        assertTrue(((Map<String, Object>) ChannelSupport.maskConfig(null)).isEmpty());
        assertTrue(((Map<String, Object>) ChannelSupport.maskConfig("   ")).isEmpty());
        // 存量脏数据不该让接口报错
        assertTrue(((Map<String, Object>) ChannelSupport.maskConfig("{not json")).isEmpty());
    }

    @Test
    @SuppressWarnings("unchecked")
    void maskValueHidesSensitiveKeysRecursively() {
        Map<String, Object> nested = new LinkedHashMap<>();
        nested.put("password", "p");
        nested.put("apiToken", "t");
        nested.put("profile", Map.of("passwd", "x", "name", "keep"));

        Map<String, Object> result = (Map<String, Object>) ChannelSupport.maskValue(nested);
        assertEquals("******", result.get("password"));
        assertEquals("******", result.get("apiToken"));
        Map<String, Object> profile = (Map<String, Object>) result.get("profile");
        assertEquals("******", profile.get("passwd"));
        assertEquals("keep", profile.get("name"));
        // 非 Map 原样返回
        assertEquals("plain", ChannelSupport.maskValue("plain"));
    }

    @Test
    void toJsonSerializesObjects() {
        assertEquals("{\"a\":1}", ChannelSupport.toJson(Map.of("a", 1)));
    }
}

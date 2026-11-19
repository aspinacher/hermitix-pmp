package com.bb_docs.hermitix.mock.server.base;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 组级会话存储单测（M04）：读写 / 默认值 / 滑动 TTL / 惰性过期 / 容量上限 / 清理。
 * 过期路径用毫秒级 TTL（包私有构造器），不 sleep 整秒。
 */
class GroupSessionStoreTest {

    @Test
    void 读写与默认值() {
        GroupSessionStore s = new GroupSessionStore(-1, 100);   // 不过期
        assertNull(s.get("k"));
        assertEquals("dft", s.get("k", "dft"));
        assertTrue(s.put("k", "v1"));
        assertEquals("v1", s.get("k"));
        assertEquals("v1", s.get("k", "dft"));   // 命中时不取默认值
        assertTrue(s.has("k"));
        s.remove("k");
        assertFalse(s.has("k"));
        assertNull(s.get("k"));
    }

    @Test
    void null键拒写_null值读为不存在() {
        GroupSessionStore s = new GroupSessionStore(-1, 100);
        assertFalse(s.put(null, "v"));
        assertFalse(s.has(null));
        s.put("k", null);
        // null 值语义上等价「不存在」（get 以 null 判缺失，文档一致）
        assertNull(s.get("k"));
    }

    @Test
    void 过期后读取视为不存在并惰性删除() throws InterruptedException {
        GroupSessionStore s = new GroupSessionStore(60, 2, true);   // 60ms
        assertTrue(s.put("k", "v"));
        assertEquals("v", s.get("k"));
        Thread.sleep(90);
        assertNull(s.get("k"));          // 过期：读不到
        assertFalse(s.has("k"));
        assertEquals(0, s.size());       // 惰性删除已生效
    }

    @Test
    void 滑动过期_写入刷新倒计时() throws InterruptedException {
        GroupSessionStore s = new GroupSessionStore(80, 1, true);   // 80ms
        assertTrue(s.put("k", "v1"));
        Thread.sleep(50);
        assertTrue(s.put("k", "v2"));    // 刷新倒计时（同键更新）
        Thread.sleep(50);                // 距首次写入 100ms > 80ms，但距刷新仅 50ms
        assertEquals("v2", s.get("k"));  // 滑动过期：仍存活
    }

    @Test
    void 负TTL按不过期处理() {
        GroupSessionStore s = new GroupSessionStore(-5, 10);
        assertTrue(s.put("k", "v"));
        assertEquals("v", s.get("k"));
        assertEquals(0, s.expiryOf());   // <=0 归一为「不过期」
    }

    @Test
    void 容量上限_新键拒写_同键更新放行() {
        GroupSessionStore s = new GroupSessionStore(-1, 2);
        assertTrue(s.put("a", 1));
        assertTrue(s.put("b", 2));
        assertFalse(s.put("c", 3));      // 第 3 个新键被拒
        assertFalse(s.has("c"));
        assertTrue(s.put("a", 11));      // 同键更新不受限
        assertEquals(11, s.get("a"));
        assertEquals(2, s.size());
        s.remove("a");                   // 先腾出容量
        assertTrue(s.put("c", 33));      // 再写新键放行
        assertEquals(33, s.get("c"));
    }

    @Test
    void clear清空全部() {
        GroupSessionStore s = new GroupSessionStore(-1, 10);
        s.put("a", 1);
        s.put("b", 2);
        s.clear();
        assertEquals(0, s.size());
        assertFalse(s.has("a"));
    }
}

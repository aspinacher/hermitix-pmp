package com.bb_docs.hermitix.load.params;

import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Java 版 params 与 Go 版的口径一致性。
 *
 * <p>与 {@code com.bb_docs.hermitix.load.throttle.ThrottleParityTest} 同一条纪律：
 * 期望值来自 Go 侧实测（internal/params 的测试与真机表现），
 * 不是"看起来对"。参数化是压测结果的**输入质量**保证——取数规则错了，
 * 后面所有指标都是脏数据。
 */
class ParamsParityTest {

    /** sequential：循环取，数据取尽后从头开始（Go 同语义）。 */
    @Test
    void sequentialWrapsAround() {
        Slot s = new Slot("users", "sequential", List.of("a", "b", "c"));
        assertEquals("a", s.next());
        assertEquals("b", s.next());
        assertEquals("c", s.next());
        assertEquals("a", s.next(), "取尽后从头循环");
        assertEquals("b", s.next());
    }

    /** random：取到的值必须来自数据源（不能造出数据里没有的值）。 */
    @Test
    void randomStaysInDomain() {
        Slot s = new Slot("users", "random", List.of("a", "b", "c"));
        for (int i = 0; i < 50; i++) {
            String v = s.next();
            assertTrue(List.of("a", "b", "c").contains(v),
                    "random 取值必须在数据源内，实得 " + v);
        }
    }

    /**
     * unique：前 N 次不重复（Go 侧真机 4 用户 3 列数据实测 4/4/3/1 次不重复），
     * 池耗尽后置 exhausted 标志且仍返回值（不抛——压测要能继续）。
     */
    @Test
    void uniqueNoRepeatUntilExhausted() {
        Slot s = new Slot("phones", "unique", List.of("p1", "p2", "p3"));
        assertEquals("p1", s.next());
        assertEquals("p2", s.next());
        assertEquals("p3", s.next());
        assertFalse(s.exhausted(), "池还没尽");
        // 第 4 次：没有未发出的值了，退化并标记
        String dup = s.next();
        assertTrue(List.of("p1", "p2", "p3").contains(dup), "耗尽后仍返回值");
        assertTrue(s.exhausted(), "耗尽必须置标志——静默重复会让唯一账号类压测悄悄失效");
    }

    /** 空数据源：明确报错（Go 侧"参数的数据源为空"）。 */
    @Test
    void emptyDataSourceThrows() {
        Slot s = new Slot("empty", "sequential", List.of());
        assertThrows(IllegalStateException.class, s::next);
    }

    /** .dat：一行一值，跳过注释与空行，去掉行尾空白。 */
    @Test
    void datSkipsCommentsAndBlank() {
        List<String> v = ParseDat.parse("# 注释\nalice \nbob\n\n  \ncarol\n");
        assertEquals(List.of("alice", "bob", "carol"), v);
    }

    /**
     * .csv：每行字段拼成一个值（{@code "a,b,c"}）——脚本里几乎总是整体使用。
     */
    @Test
    void csvJoinsColumns() {
        List<String> v = ParseCSV.parse("13800000001,111111,app\n13800000002,222222,app\n");
        assertEquals(List.of("13800000001,111111,app", "13800000002,222222,app"), v);
    }

    /** .csv：表头被谨慎剥离（首行非数字 + 后续同行数字才认定表头）。 */
    @Test
    void csvStripsHeader() {
        List<String> v = ParseCSV.parse("phone,code\n13800000001,111111\n13800000002,222222\n");
        assertEquals(2, v.size(), "表头一行应被剥掉");
        assertEquals("13800000001,111111", v.get(0));
    }

    /**
     * .csv：<b>首行就是真实数据</b>时不能剥（无脑跳首行会让 sequential
     * 整个序列偏移一位——每个用户拿到别人的数据且不报错）。
     */
    @Test
    void csvKeepsNumericFirstRow() {
        List<String> v = ParseCSV.parse("13800000001,111111\n13800000002,222222\n");
        assertEquals(2, v.size());
        assertEquals("13800000001,111111", v.get(0), "首行是数据,不能剥");
    }

    /** .csv：引号字段里的逗号不切分（CSV 存在的理由）。 */
    @Test
    void csvHandlesQuotedFields() {
        // 用 phone 列(数字)让表头判定成立:首行 phone/note 非数字、
        // 下面同列是数字——按 Go 的规则剥表头,只剩数据行。
        List<String> v = ParseCSV.parse("phone,note\n13800000001,\"张三, 创始人\"\n");
        assertEquals(1, v.size());
        assertEquals("13800000001,张三, 创始人", v.get(0),
                "引号字段里的逗号不能切分");
    }

    /**
     * Loader：每用户独立游标（unique 语义的底线）。
     *
     * <p>共享游标的话两个用户取到同一条——Go 侧 slots[userID][name]
     * 的同一结构。这里三个用户各取两次：每人都是 a,b（各自的游标）。
     */
    @Test
    void loaderIsolatesCursorsPerUser(@TempDir Path dir) throws Exception {
        java.nio.file.Files.writeString(dir.resolve("u.dat"), "a\nb\nc\n");
        Loader l = new Loader(dir,
                List.of(new Loader.ParamDecl("u", "u.dat", "sequential")));
        assertEquals("a", l.slot(1, "u", null));
        assertEquals("b", l.slot(1, "u", null));
        // 用户 2 有自己的游标,从 a 开始
        assertEquals("a", l.slot(2, "u", null));
        assertEquals("a", l.slot(3, "u", null));
        assertEquals("b", l.slot(2, "u", null));
    }

    /** 未声明的参数：明确报错（Go 的 ErrNoSuchParam），不静默走别的源。 */
    @Test
    void undeclaredParamThrows(@TempDir Path dir) {
        Loader l = new Loader(dir, List.of());
        assertThrows(IllegalStateException.class, () -> l.slot(1, "nope", null));
    }

    /** tdm. 前缀：Java 侧未装配 TDM，明确报错而不是静默走本地通道。 */
    @Test
    void tdmPrefixRejectedWhenNotWired(@TempDir Path dir) {
        Loader l = new Loader(dir, List.of());
        IllegalStateException e = assertThrows(IllegalStateException.class,
                () -> l.slot(1, "tdm.orders", null));
        assertTrue(e.getMessage().contains("TDM"), "错误要点明是 TDM 通道未装配");
    }
}
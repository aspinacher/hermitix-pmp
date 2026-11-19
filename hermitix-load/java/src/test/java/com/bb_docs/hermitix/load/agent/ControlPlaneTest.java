package com.bb_docs.hermitix.load.agent;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 运行中控制面的语义测试。
 *
 * <p>指令集与校验规则照抄 Go 的 {@code internal/scheduler.Control}
 * （含它注释里的理由：Seconds 复用一个字段防"填了那个而这个没填"；
 * setTPS=0 会被令牌桶理解成"一个请求都放不出去"，必须拒）。
 */
class ControlPlaneTest {

    /** 四种指令全部解析正确。 */
    @Test
    void parsesAllFourActions() {
        var r = ControlPlane.parse("""
                extendSeconds: 30
                setDurationSeconds: 60
                setTPS: 200
                stop
                """);
        assertEquals(4, r.actions().size());
        assertEquals(new ControlPlane.Action("extendSeconds", 30), r.actions().get(0));
        assertEquals(new ControlPlane.Action("setDurationSeconds", 60), r.actions().get(1));
        assertEquals(new ControlPlane.Action("setTPS", 200), r.actions().get(2));
        assertEquals(new ControlPlane.Action("stop", 0), r.actions().get(3));
        assertTrue(r.errors().isEmpty());
    }

    /** Go 的校验规则：extendSeconds=0 拒、setDuration<=0 拒、setTPS<=0 拒。 */
    @Test
    void rejectsIllegalValues() {
        var r = ControlPlane.parse("""
                extendSeconds: 0
                setDurationSeconds: -5
                setTPS: 0
                """);
        assertTrue(r.actions().isEmpty(), "非法值全部不能进队列");
        assertEquals(3, r.errors().size());
        assertTrue(r.errors().get(0).contains("不能为 0"), r.errors().get(0));
        assertTrue(r.errors().get(2).contains("TPS"), r.errors().get(2));
    }

    /** 未知指令拒收（一条写错的文件不能让压测意外中断——只拒这条）。 */
    @Test
    void unknownActionRejectedButOthersSurvive() {
        var r = ControlPlane.parse("""
                wat: 5
                extendSeconds: 10
                """);
        assertEquals(1, r.actions().size(), "合法的那条要活下来");
        assertEquals(1, r.errors().size());
        assertTrue(r.errors().get(0).contains("wat"));
    }

    /** 非整数拒收。 */
    @Test
    void nonIntegerValueRejected() {
        var r = ControlPlane.parse("""
                setTPS: abc
                """);
        assertTrue(r.actions().isEmpty());
        assertEquals(1, r.errors().size());
    }

    /** 裸 stop 与 stop: 前缀都认。 */
    @Test
    void stopForms() {
        var bare = ControlPlane.parse("""
                stop
                """);
        assertEquals(1, bare.actions().size());
        assertEquals("stop", bare.actions().get(0).action());

        var withReason = ControlPlane.parse("""
                stop: 改主意了
                """);
        assertEquals(1, withReason.actions().size());
    }

    /** 注释行与空行跳过。 */
    @Test
    void commentsAndBlanksSkipped() {
        var r = ControlPlane.parse("""
                # 这是注释

                extendSeconds: 5
                """);
        assertEquals(1, r.actions().size());
        assertTrue(r.errors().isEmpty());
    }

    /** read():文件不存在=空结果（不是错误）。 */
    @Test
    void readMissingFileIsEmpty(@TempDir Path dir) {
        var r = ControlPlane.read(dir.resolve("scenario.yaml"));
        assertTrue(r.actions().isEmpty());
    }

    /**
     * 深一点的验收：read 真文件 → 指令正确。
     */
    @Test
    void readRealFile(@TempDir Path dir) throws Exception {
        Files.writeString(dir.resolve("control.yaml"),
                "setTPS: 300" + System.lineSeparator(), StandardCharsets.UTF_8);
        var r = ControlPlane.read(dir.resolve("scenario.yaml"));
        assertEquals(1, r.actions().size());
        assertEquals(new ControlPlane.Action("setTPS", 300), r.actions().get(0));
    }

    /** writeStop → read 闭环（serve 的停止路径就是这两步）。 */
    @Test
    void writeStopThenRead(@TempDir Path dir) {
        ControlPlane.writeStop(dir.resolve("scenario.yaml"));
        var r = ControlPlane.read(dir.resolve("scenario.yaml"));
        assertEquals(1, r.actions().size());
        assertEquals("stop", r.actions().get(0).action());
    }

    /** writeControl → read 闭环（run/control 接口的路径）。 */
    @Test
    void writeControlThenRead(@TempDir Path dir) {
        ControlPlane.writeControl(dir.resolve("scenario.yaml"),
                ControlPlane.ACTION_SET_TPS + ": 300" + System.lineSeparator());
        var r = ControlPlane.read(dir.resolve("scenario.yaml"));
        assertEquals(new ControlPlane.Action("setTPS", 300), r.actions().get(0));
    }
}
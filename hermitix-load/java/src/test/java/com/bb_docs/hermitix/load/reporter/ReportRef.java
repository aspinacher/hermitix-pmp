package com.bb_docs.hermitix.load.reporter;

import com.bb_docs.hermitix.load.metrics.Bucket;
import com.bb_docs.hermitix.load.metrics.ErrKind;

import java.time.Duration;
import java.util.List;

/**
 * 从 Java 侧生成同一份终局报表，供与 Go 版逐字节 diff。
 *
 * 与 {@code tools/go_report_ref/main.go} 是同一份输入、同一套期望。
 * 两边的输出应当只差"总时长"那行（Go 侧 reporter 内部计时，Java 侧传固定值），
 * 其余逐字相同。阶段 3 的验收依赖这个前提。
 */
public final class ReportRef {

    /** 换行。显式构造，免得源码里的转义在编辑过程中被吃掉。 */
    private static final String NEWLINE = String.valueOf((char) 10);

    public static void main(String[] args) {
        Bucket b = new Bucket();
        b.iterations.set(1000);
        b.errors.get(ErrKind.OK).set(995);
        b.errors.get(ErrKind.TRANSPORT_ERROR).set(3);
        b.errors.get(ErrKind.CHECK_FAILED).set(2);
        b.composeMs.add(1.5);
        b.netMs.add(0.25);
        b.processMs.add(2.0);
        b.setConnReuse(0.985);
        b.addTransaction("查询订单", 3.0, ErrKind.OK);
        b.addTransaction("查询订单", 5.0, ErrKind.OK);

        var snap = TerminalReport.snapshotOf(b, Duration.ZERO, 0, 0);
        String out = TerminalReport.renderFinal(snap, List.of(
                new TerminalReport.SlaRow("查询订单P95", "p95",
                        "全局 < 800ms", "3ms", true, false)))
                + "=============================" + NEWLINE;

        // 写文件而不是打 stdout：System.out 用的是控制台代码页
        // （本机 GBK），中文会变成乱码，diff 就没法用了。
        String path = args.length > 0 ? args[0] : "bin/java_report.txt";
        try {
            java.nio.file.Files.writeString(java.nio.file.Path.of(path), out,
                    java.nio.charset.StandardCharsets.UTF_8);
        } catch (java.io.IOException e) {
            throw new RuntimeException(e);
        }
        System.out.print(out);
    }
}

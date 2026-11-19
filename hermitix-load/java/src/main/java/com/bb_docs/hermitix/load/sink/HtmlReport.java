package com.bb_docs.hermitix.load.sink;

import com.bb_docs.hermitix.load.metrics.Bucket;
import com.bb_docs.hermitix.load.metrics.ErrKind;
import com.bb_docs.hermitix.load.metrics.LatencyStat;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

/**
 * 终局汇总的 HTML 渲染。结构与 Go 版 {@code internal/sink.htmlreport} 对应：
 * 内联样式的 head + 概要 KPI + 流水线三段 + 错误分类 + 事务汇总 +
 * SLA 判定 + 数据缺口。
 *
 * <p><b>自包含是硬约束</b>：不引 CDN、不引图表库、不引字体。理由与 GUI
 * 相同——压测环境常在内网，引外链的报表在那里就是一张白纸，而"报表
 * 打不开"比"报表难看"严重得多。测试里断言产物无外链。
 *
 * <p>HTML 转义对所有用户输入（场景名、事务名）：报表会被发给别人看，
 * 不转义就是一处 XSS。
 */
final class HtmlReport {

    private HtmlReport() {
    }

    /** 一条 SLA 渲染行（字段与 reporter.SlaRow 一致，独立定义——sink 不依赖 reporter）。 */
    public record SlaRow(String name, String metric, String expected,
                         String actual, boolean passed, boolean insufficient) {
    }

    static String render(String scenario, Bucket total, double tps, double elapsedSec,
                         int dropped, int ringWrapped, List<SlaRow> slaRows) {
        StringBuilder b = new StringBuilder(4096);
        b.append(head());
        b.append("<body>\n");
        b.append(summarySection(scenario, total, tps, elapsedSec));
        b.append(pipelineSection(total));
        b.append(errorSection(total));
        b.append(txSection(total));
        b.append(slaSection(slaRows));
        b.append(gapSection(dropped, ringWrapped));
        b.append("</body>\n</html>\n");
        return b.toString();
    }

    private static String head() {
        // 样式内联,与 Go 版 reportHead 同一份(两版报表观感一致)
        return "<!DOCTYPE html>\n<html lang=\"zh-CN\">\n<head>\n"
                + "<meta charset=\"utf-8\">\n"
                + "<meta name=\"viewport\" content=\"width=device-width, initial-scale=1\">\n"
                + "<title>hermitix-load 压测报表</title>\n<style>\n"
                + ":root{--bg:#fff;--fg:#1f2328;--dim:#59636e;--line:#d1d9e0;"
                + "--ok:#1a7f37;--bad:#cf222e;--warn:#9a6700;--soft:#f6f8fa}\n"
                + "*{box-sizing:border-box}\n"
                + "body{margin:0;background:var(--bg);color:var(--fg);"
                + "font:14px/1.65 \"Microsoft YaHei\",\"PingFang SC\",system-ui,sans-serif}\n"
                + "main{max-width:980px;margin:0 auto;padding:24px 20px 60px}\n"
                + "h1{font-size:20px;margin:0 0 4px}\n"
                + ".sub{color:var(--dim);font-size:13px;margin-bottom:24px}\n"
                + "h2{font-size:15px;margin:32px 0 10px;padding-bottom:6px;"
                + "border-bottom:1px solid var(--line)}\n"
                + ".kpis{display:grid;grid-template-columns:repeat(auto-fit,minmax(140px,1fr));gap:12px}\n"
                + ".kpi{border:1px solid var(--line);border-radius:8px;padding:12px 14px;background:var(--soft)}\n"
                + ".kpi .lab{color:var(--dim);font-size:12px;margin-bottom:4px}\n"
                + ".kpi .val{font-size:22px;font-weight:600;font-variant-numeric:tabular-nums}\n"
                + ".kpi .unit{font-size:12px;color:var(--dim);font-weight:400;margin-left:3px}\n"
                + "table{width:100%;border-collapse:collapse;margin-top:8px}\n"
                + "th,td{padding:7px 10px;border-bottom:1px solid var(--line);text-align:right}\n"
                + "th:first-child,td:first-child{text-align:left}\n"
                + "th{color:var(--dim);font-weight:500;font-size:12px;background:var(--soft)}\n"
                + "td{font-variant-numeric:tabular-nums}\n"
                + ".bar{height:8px;border-radius:4px;background:var(--line);overflow:hidden;min-width:60px}\n"
                + ".bar>i{display:block;height:100%;background:#0969da}\n"
                + ".bad{color:var(--bad)} .ok{color:var(--ok)} .warn{color:var(--warn)} .dim{color:var(--dim)}\n"
                + ".sla td{vertical-align:top}\n"
                + ".note{color:var(--dim);font-size:12px;margin-top:8px}\n"
                + "footer{margin-top:40px;padding-top:14px;border-top:1px solid var(--line);"
                + "color:var(--dim);font-size:12px}\n"
                + "code{background:var(--soft);border-radius:4px;padding:1px 5px;font-size:12px}\n"
                + "</style>\n</head>\n";
    }

    private static String summarySection(String scenario, Bucket total,
                                         double tps, double elapsedSec) {
        String tpsStr = elapsedSec > 0 ? f1(tps) : "—";
        String errPct = total == null ? "0.00"
                : String.format("%.2f", total.errorRate() * 100);
        int iterations = total == null ? 0 : total.iterations.get();
        int okCount = total == null ? 0
                : total.errors.getOrDefault(ErrKind.OK, ZERO).get();

        StringBuilder b = new StringBuilder();
        b.append("<main>\n<h1>压测报表</h1>\n");
        b.append("<div class=\"sub\">场景 <code>").append(h(scenario))
                .append("</code> · 时长 ").append(durText(elapsedSec))
                .append(" · 生成于 ")
                .append(java.time.LocalDateTime.now()
                        .format(java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")))
                .append("</div>\n");
        b.append("<div class=\"kpis\">\n");
        b.append(kpi("总迭代", String.valueOf(iterations), "", ""));
        b.append(kpi("平均 TPS", tpsStr, "", ""));
        b.append(kpi("错误率", errPct, "%", pctClass(errPct)));
        b.append(kpi("成功请求", String.valueOf(okCount), "", ""));
        b.append("</div>\n");
        return b.toString();
    }

    private static String kpi(String lab, String val, String unit, String cls) {
        return "<div class=\"kpi\"><div class=\"lab\">" + h(lab) + "</div>"
                + "<div class=\"val " + cls + "\">" + h(val)
                + "<span class=\"unit\">" + h(unit) + "</span></div></div>\n";
    }

    /**
     * 流水线三段：hermitix-load 的核心能力（三段耗时分离），用横向条形把
     * 相对占比画出来——"哪一段独高一截"是一眼就该看出的结论。
     */
    private static String pipelineSection(Bucket total) {
        if (total == null) {
            return "";
        }
        record Stage(String name, LatencyStat stat) {
        }
        List<Stage> stages = List.of(
                new Stage("组装段（脚本+参数+渲染）", total.composeMs),
                new Stage("发送段（网络 I/O）", total.netMs),
                new Stage("处理段（关联+检查点）", total.processMs));

        double maxAvg = 0;
        for (Stage s : stages) {
            if (s.stat().avgMs() > maxAvg) {
                maxAvg = s.stat().avgMs();
            }
        }

        StringBuilder b = new StringBuilder();
        b.append("<h2>流水线三段耗时</h2>\n<table>\n<thead><tr><th>阶段</th><th>样本数</th>")
                .append("<th>平均</th><th>P95</th><th>最大</th><th style=\"width:180px\">占比</th></tr></thead>\n<tbody>\n");
        for (Stage s : stages) {
            double avg = s.stat().avgMs();
            double p95 = LatencyStat.percentileOf(s.stat().samples, 0.95);
            boolean hot = maxAvg > 0 && avg == maxAvg;
            double width = maxAvg > 0 ? avg / maxAvg * 100 : 0;
            b.append("<tr>");
            b.append("<td>").append(h(s.name())).append("</td>");
            b.append("<td>").append(s.stat().count).append("</td>");
            b.append("<td class=\"").append(hot ? "bad" : "").append("\">").append(f1(avg)).append("</td>");
            b.append("<td>").append(f1(p95)).append("</td>");
            b.append("<td>").append(f1(s.stat().maxMs)).append("</td>");
            b.append(String.format("<td><div class=\"bar\"><i style=\"width:%.0f%%\"></i></div></td>", width));
            b.append("</tr>\n");
        }
        b.append("</tbody>\n</table>\n");

        // 复用率低说明 keep-alive 没生效,压测数字不可信。
        if (total.connReuse() > 0) {
            String cls = "ok";
            String note = "";
            if (total.connReuse() < 0.5) {
                cls = "warn";
                note = "　复用率偏低，连接可能在反复重建，TPS 会被拉低";
            }
            b.append(String.format("<div class=\"note\">连接复用率 <span class=\"%s\">%.0f%%</span>%s</div>\n",
                    cls, total.connReuse() * 100, note));
        }
        return b.toString();
    }

    private static String errorSection(Bucket total) {
        if (total == null) {
            return "";
        }
        StringBuilder b = new StringBuilder();
        b.append("<h2>错误分类</h2>\n");
        boolean any = false;
        for (String k : ErrKind.ALL) {
            if (total.errors.getOrDefault(k, ZERO).get() > 0) {
                any = true;
                break;
            }
        }
        if (!any) {
            return b.append("<div class=\"ok\">无错误。</div>\n").toString();
        }
        b.append("<table>\n<thead><tr><th>分类</th><th>次数</th></tr></thead>\n<tbody>\n");
        for (String k : ErrKind.ALL) {
            int count = total.errors.getOrDefault(k, ZERO).get();
            if (count == 0) {
                continue;
            }
            String cls = ErrKind.OK.equals(k) ? "ok" : "bad";
            b.append(String.format("<tr><td>%s</td><td class=\"%s\">%s</td></tr>\n",
                    h(displayKind(k)), cls, count));
        }
        b.append("</tbody>\n</table>\n");
        return b.toString();
    }

    private static String displayKind(String k) {
        switch (k) {
            case "ok":
                return "成功";
            case "init_failed":
                return "初始化失败";
            case "transport_error":
                return "传输错误（连不上/超时）";
            case "protocol_error":
                return "协议错误（4xx/5xx）";
            case "check_failed":
                return "检查点未通过";
            case "script_error":
                return "脚本错误";
            default:
                return k;
        }
    }

    private static String txSection(Bucket total) {
        if (total == null || total.tx.isEmpty()) {
            return "<h2>事务汇总</h2>\n<div class=\"dim\">本次压测没有打事务点。</div>\n";
        }
        // 按名排序而非 map 遍历顺序：两份报表要能并排对照。
        List<String> names = new ArrayList<>(total.tx.keySet());
        java.util.Collections.sort(names);

        StringBuilder b = new StringBuilder();
        b.append("<h2>事务汇总</h2>\n<table>\n<thead><tr><th>事务</th><th>次数</th><th>平均</th>")
                .append("<th>P50</th><th>P95</th><th>P99</th><th>最大</th><th>失败</th></tr></thead>\n<tbody>\n");
        for (String n : names) {
            var st = total.tx.get(n);
            int failed = st.failed();
            b.append("<tr>");
            b.append("<td>").append(h(n)).append("</td>");
            b.append("<td>").append(st.latencyStat.count).append("</td>");
            b.append("<td>").append(f1(st.latencyStat.avgMs())).append("</td>");
            b.append("<td>").append(f1(LatencyStat.percentileOf(st.latencyStat.samples, 0.50))).append("</td>");
            b.append("<td>").append(f1(LatencyStat.percentileOf(st.latencyStat.samples, 0.95))).append("</td>");
            b.append("<td>").append(f1(LatencyStat.percentileOf(st.latencyStat.samples, 0.99))).append("</td>");
            b.append("<td>").append(f1(st.latencyStat.maxMs)).append("</td>");
            b.append(String.format("<td class=\"%s\">%d</td>", failed > 0 ? "bad" : "", failed));
            b.append("</tr>\n");
        }
        b.append("</tbody>\n</table>\n");
        b.append("<div class=\"note\">单位：毫秒。</div>\n");
        return b.toString();
    }

    /**
     * SLA 判定：三种状态必须区分开。<b>"数据不足"显示成"未达成"是口径
     * 错误</b>——它会让一个因为样本太少而无法判定的 SLA 看起来像真的
     * 失败了，进而触发不必要的复测。
     */
    private static String slaSection(List<SlaRow> rows) {
        if (rows == null || rows.isEmpty()) {
            return "";
        }
        StringBuilder b = new StringBuilder();
        b.append("<h2>SLA 判定</h2>\n");
        b.append("<table class=\"sla\">\n<thead><tr><th>判定项</th><th>期望</th><th>实际</th><th>结论</th></tr></thead>\n<tbody>\n");
        for (SlaRow r : rows) {
            String verdict = "未达成";
            String cls = "bad";
            if (r.insufficient()) {
                verdict = "数据不足";
                cls = "warn";
            } else if (r.passed()) {
                verdict = "达成";
                cls = "ok";
            }
            b.append("<tr>");
            b.append("<td>").append(h(r.name())).append("</td>");
            b.append("<td class=\"dim\">").append(h(r.expected())).append("</td>");
            b.append("<td>").append(h(r.actual())).append("</td>");
            b.append("<td class=\"").append(cls).append("\">").append(verdict).append("</td>");
            b.append("</tr>\n");
        }
        b.append("</tbody>\n</table>\n");
        return b.toString();
    }

    /**
     * 数据缺口：允许丢就必须让人知道丢了多少。
     * 静默丢数据的报表比没有报表更糟——它会让人基于不完整的数据下结论。
     */
    private static String gapSection(int dropped, int ringWrapped) {
        if (dropped == 0 && ringWrapped == 0) {
            return "";
        }
        StringBuilder b = new StringBuilder();
        b.append("<h2>数据缺口</h2>\n<ul>\n");
        if (dropped > 0) {
            b.append(String.format("<li class=\"warn\">%d 个聚合桶因出口拥塞被丢弃，下述统计存在缺口。</li>\n", dropped));
        }
        if (ringWrapped > 0) {
            b.append(String.format("<li class=\"warn\">环形缓冲回绕 %d 次，内存中的逐秒序列已不完整。</li>\n", ringWrapped));
        }
        b.append("</ul>\n");
        return b.toString();
    }

    private static String h(String s) {
        if (s == null) {
            return "";
        }
        // HTML 转义(与 Go 的 html.EscapeString 对齐):场景名/事务名都来自
        // 用户输入,不转义就是一处 XSS——而报表是会被发给别人看的。
        StringBuilder sb = new StringBuilder(s.length() + 16);
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '&':
                    sb.append("&" + "amp;");
                    break;
                case '<':
                    sb.append("&" + "lt;");
                    break;
                case '>':
                    sb.append("&" + "gt;");
                    break;
                case '"':
                    sb.append("&#34;");
                    break;
                case '\'':
                    sb.append("&" + "#39;");
                    break;
                default:
                    sb.append(c);
            }
        }
        return sb.toString();
    }

    private static String f1(double f) {
        return String.format("%.1f", f);
    }

    private static String durText(double sec) {
        if (sec <= 0) {
            return "—";
        }
        Duration d = Duration.ofNanos((long) (sec * 1e9));
        return fmtDuration(d);
    }

    /** 与 Go 的 Duration.String() 同形状(1.234s / 1m2.5s)。 */
    private static String fmtDuration(Duration d) {
        long totalMs = d.toMillis();
        if (totalMs < 1000) {
            return totalMs + "ms";
        }
        double sec = totalMs / 1000.0;
        if (totalMs < 60_000) {
            return trimDot(sec) + "s";
        }
        long min = totalMs / 60_000;
        double rest = (totalMs % 60_000) / 1000.0;
        return min + "m" + trimDot(rest) + "s";
    }

    private static String trimDot(double v) {
        String s = String.format("%.3f", v);
        while (s.endsWith("0")) {
            s = s.substring(0, s.length() - 1);
        }
        if (s.endsWith(".")) {
            s = s.substring(0, s.length() - 1);
        }
        return s;
    }

    private static String pctClass(String p) {
        // 错误率 ≥1% 标红(常用值,不引入配置)。
        double v;
        try {
            v = Double.parseDouble(p.trim());
        } catch (NumberFormatException e) {
            v = 0;
        }
        return v >= 1 ? "bad" : "ok";
    }

    private static final java.util.concurrent.atomic.AtomicInteger ZERO =
            new java.util.concurrent.atomic.AtomicInteger();
}

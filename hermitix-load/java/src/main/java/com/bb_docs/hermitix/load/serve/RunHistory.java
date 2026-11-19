package com.bb_docs.hermitix.load.serve;

import com.bb_docs.hermitix.load.json.Json;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

/**
 * 运行历史（多项目多次迭代的核心）。
 *
 * <p><b>为什么需要</b>：项目定位是"给很多项目的多次迭代使用"——
 * 一次压测的结果不是终点，**要能回看上一次/上上次**才能判断
 * "这次比上次快了多少、错误率降了吗"。此前产物名 = 场景名，
 * 同名场景再跑直接覆盖，历史无从谈起。
 *
 * <p>数据源：每次运行的独立目录（{@code <产物根>/<场景名>/<时间戳>/}）
 * 下的终局 json 快照。扫描 + 解析 summary，取出场景名/时间/迭代/
 * 错误率/TPS/SLA 结论。
 */
public final class RunHistory {

    private RunHistory() {
    }

    /**
     * 扫描产物根目录,返回运行历史(新→旧)。
     *
     * @param roots 产物根目录列表(场景里配置的 sinks dir + 工作目录/out)
     */
    public static List<Map<String, Object>> scan(List<Path> roots) {
        List<Map<String, Object>> out = new ArrayList<>();
        // 同一产物可能被多个根扫到(workDir 与 workDir/out 互相覆盖)——
        // 按绝对路径去重,否则历史列表每条出现两次。
        java.util.Set<String> seen = new java.util.HashSet<>();
        for (Path root : roots) {
            if (root == null || !Files.isDirectory(root)) {
                continue;
            }
            try (var walk = Files.walk(root, 4)) {
                for (Path p : walk.toList()) {
                    if (!Files.isRegularFile(p)) {
                        continue;
                    }
                    String fn = p.getFileName().toString();
                    if (!fn.endsWith(".json") || fn.endsWith(".jsonl")) {
                        continue;
                    }
                    // 排除 jsonl 的兄弟文件与配置类 json
                    Map<String, Object> item = readSummary(p);
                    if (item != null
                            && seen.add(String.valueOf(item.get("artifact")))) {
                        out.add(item);
                    }
                }
            } catch (IOException ignored) {
                // 扫不动就跳过——历史列表不该让请求失败
            }
        }
        out.sort(Comparator.comparing(
                (Map<String, Object> m) -> String.valueOf(m.get("at")),
                Comparator.reverseOrder()));
        return out;
    }

    /** 解析一个终局 json 快照;不是 summary 形状就返回 null。 */
    private static Map<String, Object> readSummary(Path p) {
        try {
            String txt = Files.readString(p, StandardCharsets.UTF_8);
            var v = Json.parseObject(txt);
            var total = Json.objField(v, "total");
            if (total == null) {
                return null;
            }
            Map<String, Object> m = new java.util.LinkedHashMap<>();
            m.put("scenario", Json.strField(v, "scenario", p.getFileName().toString()));
            m.put("artifact", p.toAbsolutePath().toString());
            m.put("iterations", (long) Json.numFieldOr(total, "iterations", 0));
            m.put("tps", Json.numFieldOr(v, "tps", 0));
            m.put("elapsedSec", Json.numFieldOr(v, "elapsedSec", 0));
            m.put("at", fileTime(p));
            // SLA 结论(有则带)
            Object sla = v.get("sla");
            if (sla != null && !String.valueOf(sla).isBlank() && !"null".equals(String.valueOf(sla))) {
                m.put("sla", sla);
            }
            return m;
        } catch (Exception ignored) {
            return null;
        }
    }

    /** 文件修改时间(毫秒)——作为运行时刻。 */
    private static long fileTime(Path p) {
        try {
            return Files.getLastModifiedTime(p).toMillis();
        } catch (IOException e) {
            return 0;
        }
    }
}

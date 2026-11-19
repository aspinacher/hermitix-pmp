package com.bb_docs.hermitix.orbit.perf;

import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * 脚本引擎**内容识别**（S-187）——服务端兜底。
 *
 * <p>引擎由脚本内容推出，前端 {@code ScriptDetect.ts} 是同一套信号的镜像。服务端再判一次的原因：
 * 前端可被绕过（直接调接口 / 别的客户端），而引擎一旦与实际脚本不符，编辑器 / 高级配置 / 执行链
 * 会一路错下去。故在**保存脚本**这一步服务端复判一次。</p>
 *
 * <p>只按**确定性信号**判（根元素 / import 声明 / 类签名），不猜；**认不出返回 null**——不硬塞默认引擎。
 * 判得出就回写 engine，判不出只把结果回报给调用方（可能本就是自定义引擎的脚本，服务端不该替它拍板）。</p>
 */
final class ScriptEngineDetect {

    private ScriptEngineDetect() {
    }

    /** 识别结果：{@code engineId==null} 表示认不出；{@code reason} 是给用户看的依据。 */
    record Detection(String engineId, String reason) {
        boolean found() {
            return engineId != null;
        }
    }

    // ① JMX：XML 且根元素是 jmeterTestPlan —— 最强确定性信号
    private static final Pattern JMX_ROOT = Pattern.compile("<jmeterTestPlan[\\s>]");
    // ② k6：ES module 从 'k6' / 'k6/http' 导入（或 require('k6…
    private static final Pattern K6_IMPORT =
            Pattern.compile("\\bfrom\\s+['\"]k6(/[a-z]+)?['\"]|\\brequire\\(\\s*['\"]k6");
    // ③ Gatling：Scala extends Simulation
    private static final Pattern GATLING =
            Pattern.compile("\\bextends\\s+Simulation\\b|\\bclass\\s+\\w+\\s+extends\\s+\\w*Simulation");
    // ④ Locust：Python 继承 HttpUser / TaskSet，或用 @task 装饰器
    private static final Pattern LOCUST =
            Pattern.compile("\\bclass\\s+\\w+\\s*\\(\\s*HttpUser\\s*\\)"
                    + "|\\bclass\\s+\\w+\\s*\\(\\s*TaskSet\\s*\\)|@task\\b");

    /**
     * 按内容识别引擎。
     *
     * @param content 脚本正文
     * @param engines 平台引擎清单（{@link PerfSupport#engines} 的返回，含自定义）
     */
    static Detection detect(String content, List<Map<String, Object>> engines) {
        String text = content == null ? "" : content.trim();
        if (text.isEmpty()) {
            return new Detection(null, "脚本为空，无法识别");
        }

        if (text.startsWith("<")) {
            if (JMX_ROOT.matcher(text).find()) {
                return pick(engines, "jmx", "按 jmeterTestPlan 根元素判定",
                        "认得出是 JMX 脚本，但引擎清单里没有 jmx 格式的引擎");
            }
            return new Detection(null, "是 XML，但根元素不是 jmeterTestPlan");
        }

        if (K6_IMPORT.matcher(text).find()) {
            // 兜底：某些清单把 k6 记成 javascript 格式
            String id = byFormat(engines, "k6");
            if (id == null) {
                return pick(engines, "javascript", "按 k6 导入声明判定",
                        "认得出是 k6 脚本，但引擎清单里没有对应格式");
            }
            return new Detection(id, "按 k6 导入声明判定");
        }

        if (GATLING.matcher(text).find()) {
            return pick(engines, "gatling", "按 extends Simulation 判定",
                    "认得出是 Gatling 仿真，但引擎清单里没有对应格式");
        }

        if (LOCUST.matcher(text).find()) {
            return pick(engines, "locust", "按 HttpUser / @task 判定",
                    "认得出是 Locust 脚本，但引擎清单里没有对应格式");
        }

        return new Detection(null,
                "认不出是哪种压测引擎的脚本（既非 JMX / k6 / Gatling / Locust 的特征形态）");
    }

    /** 命中某格式 → 成功结果；清单里没有该格式 → 认得出但无引擎可落。 */
    private static Detection pick(List<Map<String, Object>> engines, String format,
                                  String hitReason, String missReason) {
        String id = byFormat(engines, format);
        return id != null ? new Detection(id, hitReason) : new Detection(null, missReason);
    }

    /** 引擎清单里按 scriptFormat 找引擎 id；找不到返回 null。 */
    private static String byFormat(List<Map<String, Object>> engines, String format) {
        if (engines == null) {
            return null;
        }
        for (Map<String, Object> item : engines) {
            if (item != null && format.equals(String.valueOf(item.get("scriptFormat")))) {
                return String.valueOf(item.get("id"));
            }
        }
        return null;
    }
}

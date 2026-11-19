package com.bb_docs.hermitix.load.agent;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * 运行中控制面：解析场景目录的 {@code control.yaml} 指令。
 *
 * <p><b>指令集与校验规则照抄 Go 版 {@code internal/scheduler.Control}</b>
 * （字段名/常量值/非法值拒收的语义逐条对应），四种指令：
 * <pre>
 *   extendSeconds: 30      # 当前 deadline 基础上延长 30 秒(负值提前结束)
 *   setDurationSeconds: 60 # 总时长改为 60 秒(相对启动时刻)
 *   setTPS: 200            # 改目标 TPS(仅 fixed 有效;open/closed 由调用方拒)
 *   stop                   # 立即停止
 * </pre>
 * <b>为什么 Seconds 复用一个字段</b>（Go 的原注释）：延长秒数/新总时长/
 * 新 TPS 都是一个数字——两份可填的数字放一起，必然出现"填了那个而这个
 * 没填"的静默错误，那是压测工具最贵的错误类型。
 */
public final class ControlPlane {

    // 指令常量(与 Go 的 scheduler 常量逐字一致——线协议)。
    public static final String ACTION_EXTEND_SECONDS = "extendSeconds";
    public static final String ACTION_SET_DURATION_SECONDS = "setDurationSeconds";
    public static final String ACTION_STOP = "stop";
    public static final String ACTION_SET_TPS = "setTPS";

    /** 一条运行中指令。 */
    public record Action(String action, int seconds) {
    }

    private ControlPlane() {
    }

    /** 读取并解析 control.yaml。文件不存在返回空结果（不是错误）。 */
    public static ParseResult read(Path scenarioPath) {
        Path control = scenarioPath.toAbsolutePath().getParent()
                .resolve("control.yaml");
        if (!Files.isRegularFile(control)) {
            return new ParseResult(List.of(), List.of());
        }
        String raw;
        try {
            raw = Files.readString(control, StandardCharsets.UTF_8);
        } catch (IOException e) {
            // 读不了当没有指令——压测不该被控制文件搞崩
            return new ParseResult(List.of(), List.of());
        }
        return parse(raw);
    }

    /**
     * 解析指令文本。支持两种写法（与 Go 的 ReadControlFile 兼容）：
     * <pre>
     *   extendSeconds: 30    # 键:值 形式
     *   stop                 # 裸指令
     * </pre>
     * 非法指令（未知 action / 非法数值）<b>跳过并收集</b>——一条写错的
     * 文件不能让压测意外中断（Go 的 Submit 同一条语义），错误逐条返回。
     */
    public static ParseResult parse(String raw) {
        List<Action> ok = new ArrayList<>();
        List<String> errors = new ArrayList<>();
        for (String line : raw.split("\n")) {
            String t = line.trim();
            if (t.isEmpty() || t.startsWith("#")) {
                continue;
            }
            int colon = t.indexOf(':');
            if (colon < 0) {
                // 裸指令
                if (ACTION_STOP.equalsIgnoreCase(t)) {
                    ok.add(new Action(ACTION_STOP, 0));
                } else {
                    errors.add("未知指令: " + t);
                }
                continue;
            }
            String key = t.substring(0, colon).trim();
            // "stop: 原因" 形式：冒号后是给**人**看的原因，不是数值——
            // 按裸 stop 处理（实测写成 key:val 后走数值分支被拒，
            // "stop: 改主意了"变成一条错误而压测没停）。
            if (ACTION_STOP.equalsIgnoreCase(key)) {
                ok.add(new Action(ACTION_STOP, 0));
                continue;
            }
            String val = t.substring(colon + 1).trim();
            int seconds;
            try {
                seconds = Integer.parseInt(val);
            } catch (NumberFormatException e) {
                errors.add(key + " 的值不是整数: " + val);
                continue;
            }
            switch (key) {
                case ACTION_EXTEND_SECONDS -> {
                    if (seconds == 0) {
                        errors.add("延长秒数不能为 0");
                    } else {
                        ok.add(new Action(key, seconds));
                    }
                }
                case ACTION_SET_DURATION_SECONDS -> {
                    if (seconds <= 0) {
                        errors.add("目标总时长必须大于 0");
                    } else {
                        ok.add(new Action(key, seconds));
                    }
                }
                case ACTION_SET_TPS -> {
                    // 0 会被令牌桶理解成"一个请求都放不出去"——比不调整
                    // 严重得多的故障形态，必须在这里拒掉（Go 同一条）。
                    if (seconds <= 0) {
                        errors.add("目标 TPS 必须大于 0");
                    } else {
                        ok.add(new Action(key, seconds));
                    }
                }
                case ACTION_STOP -> ok.add(new Action(ACTION_STOP, 0));
                default -> errors.add("未知指令: " + key);
            }
        }
        return new ParseResult(ok, errors);
    }

    /** 解析结果：合法指令 + 每条被拒原因。 */
    public record ParseResult(List<Action> actions, List<String> errors) {
    }

    /**
     * 便捷：写一条 stop 指令到控制文件（serve/桌面的停止路径用）。
     */
    public static void writeStop(Path scenarioPath) {
        writeControl(scenarioPath, "stop\n");
    }

    /** 写一条指令（serve 的 run/control 接口用）。 */
    public static void writeControl(Path scenarioPath, String content) {
        Path control = scenarioPath.toAbsolutePath().getParent()
                .resolve("control.yaml");
        try {
            Files.writeString(control, content, StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new IllegalStateException("写控制文件失败: " + e.getMessage(), e);
        }
    }
}

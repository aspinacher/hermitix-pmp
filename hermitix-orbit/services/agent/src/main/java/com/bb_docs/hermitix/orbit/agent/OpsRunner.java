package com.bb_docs.hermitix.orbit.agent;

import tools.jackson.databind.JsonNode;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.concurrent.TimeUnit;

/**
 * 执行机上的**运维命令执行器**：把平台下发的命令在本机跑掉，回传退出码与输出。
 *
 * <p>面向「运维中心」的三类任务：**部署**（组件命令，通常自己就 detach 了）、**停止**（组件的停止命令）、
 * **命令**（编排里的一步）。命令按 shell 语义解析：POSIX 用 {@code sh -c}、Windows 用 {@code cmd /c}；
 * 工作目录不存在就建；超时强杀并返回退出码 -1。</p>
 *
 * <p>输出**边跑边读**：命令的输出量不可预知，等 {@code waitFor} 之后再读会在管道缓冲区写满时死锁——
 * 所以开一条读线程一直读到流结束，再等进程退出。</p>
 */
final class OpsRunner {

    private static final System.Logger LOG = System.getLogger(OpsRunner.class.getName());

    /** 回传输出上限（字符）：库里只留尾部，报错信息通常在最后 */
    private static final int MAX_OUTPUT = 8000;

    /** 一次执行的结局 */
    record Result(int exitCode, String output) {

        boolean ok() {
            return exitCode == 0;
        }
    }

    Result run(JsonNode task) {
        String command = task.path("command").asString("");
        String workDir = task.path("workDir").asString("");
        int timeoutSec = task.path("timeoutSec").asInt(300);
        String kind = task.path("kind").asString("");
        if (command.isBlank()) {
            return new Result(-1, "命令为空");
        }
        // 脚本类型（编排步骤）：kind = `SCRIPT:<解释器标识>`——落临时文件用解释器跑。
        // **命令模板由平台下发**（scriptCmd）：解释器清单是数据（表 ops_interpreter，用户可自己加），
        // agent 不查库 ⇒ 模板随任务带下来，agent 不用按类型名 switch（S-227）。
        if (kind.startsWith("SCRIPT:")) {
            String scriptCmd = task.path("scriptCmd").asString("");
            String scriptExt = task.path("scriptExt").asString(".txt");
            return runScript(kind.substring("SCRIPT:".length()), scriptCmd, scriptExt,
                    command, workDir, timeoutSec);
        }
        ProcessBuilder builder = isWindows()
                ? new ProcessBuilder("cmd", "/c", command)
                : new ProcessBuilder("sh", "-c", command);
        return execute(builder, workDir, timeoutSec);
    }

    /**
     * 按脚本类型执行：把脚本落到临时文件，再按**平台下发的命令模板**跑。
     *
     * <p>模板形如 {@code python3 {file}} · {@code pwsh -NoProfile -File {file}}：
     * 按**空白**切成进程参数，{@code {file}} 换成脚本文件路径。</p>
     *
     * <p><b>为什么按空白切而不是交给 shell</b>：模板是给管理员配的一行命令，不是 shell 表达式——
     * 走 shell 要处理引号 / 转义 / 注入一整套；直接切成 argv 更安全也更可预测。</p>
     *
     * <p><b>解释器需在目标机 PATH 上</b>（与 docker / kubectl CLI 同哲学）：
     * 平台不往目标机塞运行时。</p>
     */
    private Result runScript(String interpreter, String scriptCmd, String scriptExt,
                            String script, String workDir, int timeoutSec) {
        String kind = interpreter == null ? "" : interpreter.trim().toUpperCase(Locale.ROOT);
        File dir = prepareDir(workDir);
        File file = null;
        try {
            String extension = scriptExt == null || scriptExt.isBlank() ? ".txt" : scriptExt;
            if (!extension.startsWith(".")) {
                extension = "." + extension;
            }
            file = File.createTempFile("ops-script-", extension, dir);
            try (java.io.OutputStream out = new java.io.FileOutputStream(file)) {
                out.write(script.getBytes(StandardCharsets.UTF_8));
            }
            ProcessBuilder builder = scriptCommand(scriptCmd, file);
            if (builder == null) {
                return new Result(-1, "解释器 " + kind + " 没有配置命令模板（平台侧「运维中心 › 解释器」里补上）");
            }
            return execute(builder, workDir, timeoutSec);
        } catch (Exception failure) {
            LOG.log(System.Logger.Level.WARNING, "脚本执行失败：{0}", failure.toString());
            return new Result(-1, "执行失败：" + failure.getMessage());
        } finally {
            if (file != null) {
                //noinspection ResultOfMethodCallIgnored
                file.delete();
            }
        }
    }

    /**
     * 解析命令模板里的**平台变量占位符**（与平台侧同一套规则）。
     *
     * <p>{@code {python}} / {@code {powershell}} 随平台解析——解释器命令模板是**数据**，
     * 同一份数据要能在 Windows 与 POSIX 上都用。</p>
     */
    private static String resolveTemplateVars(String template) {
        String resolved = template;
        if (resolved.contains("{python}")) {
            resolved = resolved.replace("{python}", isWindows() ? "python" : "python3");
        }
        if (resolved.contains("{powershell}")) {
            resolved = resolved.replace("{powershell}", isWindows() ? "powershell" : "pwsh");
        }
        return resolved;
    }

    /**
     * 命令模板 → 进程命令（{@code {file}} 是脚本路径占位符）。
     *
     * <p>与平台侧 {@code OpsSupport.scriptCommand} **同一套规则**（空白切分 + 占位符替换）。</p>
     */
    private static ProcessBuilder scriptCommand(String template, File file) {
        if (template == null || template.isBlank()) {
            return null;
        }
        String resolved = resolveTemplateVars(template).replace("{file}", file.getAbsolutePath());
        java.util.List<String> args = new java.util.ArrayList<>();
        for (String part : resolved.trim().split("\\s+")) {
            if (!part.isEmpty()) {
                args.add(part);
            }
        }
        if (args.isEmpty()) {
            return null;
        }
        return new ProcessBuilder(args);
    }

    /** 建工作目录（不存在就建）并作为子进程 cwd。 */
    private File prepareDir(String workDir) {
        if (workDir == null || workDir.isBlank()) {
            return null;
        }
        File dir = new File(workDir);
        if (!dir.isDirectory()) {
            dir.mkdirs();
        }
        return dir.isDirectory() ? dir : null;
    }

    /** 起进程、边读边合并输出、按超时强杀。 */
    private Result execute(ProcessBuilder builder, String workDir, int timeoutSec) {
        File dir = prepareDir(workDir);
        if (dir != null) {
            builder.directory(dir);
        }
        builder.redirectErrorStream(true);
        try {
            Process process = builder.start();
            StringBuilder captured = new StringBuilder();
            Thread reader = new Thread(() -> {
                try (InputStream in = process.getInputStream()) {
                    byte[] buffer = new byte[4096];
                    int read;
                    while ((read = in.read(buffer)) > 0) {
                        captured.append(new String(buffer, 0, read, StandardCharsets.UTF_8));
                    }
                } catch (IOException ignored) {
                    // 进程被杀时读线程收尾即可
                }
            }, "ops-read");
            reader.setDaemon(true);
            reader.start();
            boolean finished = process.waitFor(Math.max(1, timeoutSec), TimeUnit.SECONDS);
            if (!finished) {
                process.destroyForcibly();
            }
            reader.join(2000);
            if (!finished) {
                return new Result(-1, clip("命令超时（>" + timeoutSec + "s）\n" + captured));
            }
            return new Result(process.exitValue(), clip(captured.toString()));
        } catch (Exception failure) {
            LOG.log(System.Logger.Level.WARNING, "运维命令执行失败：{0}", failure.toString());
            return new Result(-1, "执行失败：" + failure.getMessage());
        }
    }

    private static String clip(CharSequence output) {
        String text = output == null ? "" : output.toString();
        return text.length() <= MAX_OUTPUT ? text : "...（已截断）\n" + text.substring(text.length() - MAX_OUTPUT);
    }

    private static boolean isWindows() {
        return System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win");
    }
}

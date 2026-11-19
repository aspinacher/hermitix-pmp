package com.bb_docs.hermitix.orbit.ops;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.Arrays;
import java.util.List;
import java.util.Map;

/**
 * **脚本解释器清单**（`/api/v1/ops/interpreters`，S-227）——**数据化**，不写死在代码里。
 *
 * <p><b>为什么要有这个</b>：此前解释器是代码里的白名单
 * （{@code OpsSupport.INTERPRETERS} = SHELL / BASH / PYTHON / GROOVY / POWERSHELL 五种）——
 * 加一种解释器要**改代码 + 重新发版**，而用户真正关心的是「目标机上装了什么」，
 * 平台本该**让他自己配**。这与设备类型是同一类问题：
 * **类型清单归数据管，不归代码管**。</p>
 *
 * <p><b>与设备类型同一范式</b>：表 + 内置种子（{@code builtin} 标记）+ 幂等补种 +
 * 内置不可删（删了动作里的引用就悬空）。</p>
 *
 * <p><b>命令模板</b>：{@code command} 里 {@code {file}} 是脚本文件路径的占位符，
 * 其余原样作为进程参数。例：{@code python3 {file}} ·
 * {@code pwsh -NoProfile -NonInteractive -ExecutionPolicy Bypass -File {file}}。
 * ⇒ <b>加一种解释器只加一行数据</b>，不必改代码。</p>
 *
 * <p><b>SHELL 是特殊的</b>：它走 {@code sh -c} / {@code cmd /c}（**单行命令语义**，
 * 不是脚本文件），故命令模板留空、由执行链特判。</p>
 */
public class OpsInterpreterHandler implements ApiHandler {

    /**
     * 内置解释器：code · 名称 · 扩展名 · **命令模板** · 说明。
     *
     * <p>SHELL 的命令模板**留空**——它走 {@code sh -c}（单行命令语义），不是脚本文件。</p>
     *
     * <p><b>{@code {python}} / {@code {powershell}} 是平台变量占位符</b>：随平台解析
     * （Windows 上是 {@code python} / {@code powershell}，其他是 {@code python3} / {@code pwsh}）。
     * 模板是**数据**，不能把两种平台各写一条（用户看到重复项）；
     * 也不能写死一种（另一平台跑不了）⇒ 用占位符。</p>
     */
    private static final List<String[]> BUILTIN = List.of(
            new String[]{"SHELL", "Shell（单行命令）", "", "",
                    "默认类型：命令按 sh -c / cmd /c 执行（单行命令语义，不是脚本文件）"},
            new String[]{"BASH", "Bash 脚本", ".sh", "bash {file}",
                    "把脚本落成 .sh 临时文件，用 bash 跑（需目标机 PATH 上有 bash）"},
            new String[]{"PYTHON", "Python 脚本", ".py", "{python} {file}",
                    "把脚本落成 .py 临时文件，用 python3 跑（Windows 上用 python）"},
            new String[]{"GROOVY", "Groovy 脚本", ".groovy", "groovy {file}",
                    "把脚本落成 .groovy 临时文件，用 groovy 跑（**目标机须自行安装 groovy**）"},
            new String[]{"POWERSHELL", "PowerShell 脚本", ".ps1",
                    "{powershell} -NoProfile -NonInteractive -ExecutionPolicy Bypass -File {file}",
                    "把脚本落成 .ps1 临时文件，用 pwsh / powershell 跑（Windows 上用 powershell）"},
            new String[]{"LUA", "Lua 脚本", ".lua", "lua {file}",
                    "把脚本落成 .lua 临时文件，用 lua 跑——**目标机须自行安装 lua**（OpenResty 运行时机内自带）；平台不内嵌解释器（S-221 口径）"});

    @Override
    public Object handle(ScriptContext ctx) {
        String method = ctx.request.method == null ? "GET" : ctx.request.method.toUpperCase();
        boolean hasId = ctx.request.pathVars != null && ctx.request.pathVars.get("id") != null;
        if ("GET".equals(method)) {
            if (!hasId) {
                seedBuiltin(ctx);
                return ctx.ok(ctx.db.list(ctx.sql("interpreter.list")));
            }
            Map<String, Object> row = ctx.db.one(ctx.sql("interpreter.get"), Arrays.asList(ctx.pathId()));
            return row == null ? ctx.error(1004, "解释器不存在") : ctx.ok(row);
        }
        if ("DELETE".equals(method)) {
            long id = ctx.pathId();
            Map<String, Object> row = ctx.db.one(ctx.sql("interpreter.get"), Arrays.asList(id));
            if (row == null) {
                return ctx.error(1004, "解释器不存在");
            }
            if (OpsSupport.asLong(row.get("builtin")) == 1) {
                return ctx.error(1005, "内置解释器不可删除（动作库在用它们，删了动作就失去执行入口）");
            }
            ctx.db.execute(ctx.sql("interpreter.delete"), Arrays.asList(id));
            return ctx.ok(Map.of("deleted", true));
        }
        return save(ctx, "POST".equals(method));
    }

    private Object save(ScriptContext ctx, boolean create) {
        Map<String, Object> body = ctx.request.body();
        String code = OpsSupport.text(body.get("code"));
        if (code == null || code.isEmpty()) {
            return ctx.error(1001, "解释器标识不能为空");
        }
        code = code.trim().toUpperCase(java.util.Locale.ROOT);
        String command = OpsSupport.text(body.get("command"));
        if (command == null) {
            command = "";
        }
        // 命令模板里必须有 `{file}` 占位符——否则脚本文件路径没地方插，
        // 执行时会拿一条**没有脚本路径**的命令去跑（症状极难查）。
        if (!command.isEmpty() && !command.contains("{file}")) {
            return ctx.error(1001, "命令模板里必须有 {file} 占位符（脚本文件的路径插在这里）");
        }
        String now = ctx.now();
        String name = OpsSupport.nonEmpty(body.get("name"), code);
        String extension = OpsSupport.text(body.get("extension"));
        String description = OpsSupport.text(body.get("description"));
        if (create) {
            Map<String, Object> dup = ctx.db.one(ctx.sql("interpreter.existsCode"), Arrays.asList(code));
            if (dup != null && OpsSupport.asLong(dup.get("c")) > 0) {
                return ctx.error(1005, "同名解释器已存在");
            }
            long id = ctx.db.insert(ctx.sql("interpreter.insert"),
                    Arrays.asList(code, name, extension, command, description, now, now));
            return ctx.ok(Map.of("id", id));
        }
        long id = ctx.pathId();
        Map<String, Object> row = ctx.db.one(ctx.sql("interpreter.get"), Arrays.asList(id));
        if (row == null) {
            return ctx.error(1004, "解释器不存在");
        }
        if (OpsSupport.asLong(row.get("builtin")) == 1) {
            return ctx.error(1005, "内置解释器不可修改（要改就新建一个）");
        }
        ctx.db.execute(ctx.sql("interpreter.update"),
                Arrays.asList(code, name, extension, command, description, now, id));
        return ctx.ok(Map.of("id", id));
    }

    /** 内置解释器按 code 幂等补种（老库升级后能补上；已存在的不动，用户改过的保留）。 */
    static void seedBuiltin(ScriptContext ctx) {
        String now = ctx.now();
        for (String[] item : BUILTIN) {
            Map<String, Object> dup = ctx.db.one(ctx.sql("interpreter.existsCode"), Arrays.asList(item[0]));
            if (dup != null && OpsSupport.asLong(dup.get("c")) > 0) {
                continue;
            }
            ctx.db.insert(ctx.sql("interpreter.insertBuiltin"),
                    Arrays.asList(item[0], item[1], item[2], item[3], item[4], now, now));
        }
    }
}

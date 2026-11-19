package com.bb_docs.hermitix.orbit.mock;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * 「挡板实例」**打包交易组**（`GET /api/v1/mock-instances/{id}/package`，`mock:view`）——
 * 把某个挡板实例下配置好的规则打成 **disguiser 认识的交易组 zip**，投放到实例的 `tools/scripts/httpServer/`
 * 即被热加载（默认 5s）。
 *
 * <p>zip 结构：**根层即各交易目录**（每个目录含 `transaction.yaml` + `main.groovy`）——disguiser 要求
 * 「zip 根直接是交易目录，**不要**多包一层组名」；文件名 `<实例名>.zip`（组名取文件名）。</p>
 *
 * <p>响应体直接以 {@code response.body('…')} 原样回（默认 `Content-Type: application/json`），
 * 故配置里的 JSON 文本会被原样吐出；`delayMs > 0` 时脚本先 `Thread.sleep`。</p>
 */
public class MockTxnPackage implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        Long instanceId = ctx.pathId();
        Map<String, Object> instance = ctx.db.one(ctx.sql("mock.instance.get"), Arrays.asList(instanceId));
        if (instance == null) {
            return ctx.error(1004, "挡板实例不存在");
        }
        List<Map<String, Object>> rows = ctx.db.list(ctx.sql("mock.rule.forPack"), Arrays.asList(instanceId));
        if (rows.isEmpty()) {
            return ctx.error(1004, "该挡板实例下没有可打包的规则：" + instance.get("name"));
        }
        // **合规闸门**（S-221，并入 S-183）：打包前再查一遍脚本。
        //
        // **为什么保存时查过还要查**：规则可能在「保存之后、配置被改过」之后才变得不合规
        // （规则集本身被改、或脚本是绕过保存口直接写库的）。而**打包是最后一道闸**——
        // 下发的内容正是从这里出去的，拦在这里就拦住了下发（不重复在 ops 侧再拦一道）。
        // **闸门语言分发**（S-182 P1）：按实例 runtime 的 script_language 传参（disguiser 回落 groovy，行为不变）。
        String scriptLanguage = MockRuntimeHandler.scriptLanguageOfInstance(ctx, instanceId);
        String rejected = firstBlockingViolation(ctx, rows, scriptLanguage);
        if (rejected != null) {
            return ctx.error(1001, "脚本不合规，已阻止打包：" + rejected);
        }
        // **打包按 runtime 分发**（S-182 P1，40 册 §四）：disguiser（空回落）走既有 buildZip 一字不动；
        // openresty 走 OpenRestyTxnPackage（conf/ + lua/ 结构）。响应形状两种运行时一致。
        boolean openresty = MockRuntimeHandler.OPENRESTY_RUNTIME.equals(text(instance.get("runtimeCode")));
        byte[] zip;
        try {
            zip = openresty ? OpenRestyTxnPackage.buildZip(instance, rows) : buildZip(rows);
        } catch (OpenRestyTxnPackage.Reject reject) {
            // 语义性拒绝（conf 未保存 1001 / 没有 lua 规则 1004）——不是打包失败，码原样给用户
            return ctx.error(reject.code, reject.getMessage());
        } catch (Exception error) {
            return ctx.error(1007, "打包失败：" + error.getMessage());
        }
        // **记「最后打包时间」**（S-221）：此前没有这个信息，用户不知道
        // 「现在打包出来的这版规则」是什么时候产生的。记上，界面才能显示。
        ctx.db.execute(ctx.sql("mock.instance.markPacked"), Arrays.asList(ctx.now(), instanceId));
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("fileName", sanitize(text(instance.get("name"))) + ".zip");
        result.put("size", zip.length);
        // openresty：空脚本规则跳过不进包——计数给**实际进包**的条数（40 册 §四）
        result.put("txnCount", openresty ? OpenRestyTxnPackage.packable(rows).size() : rows.size());
        result.put("content", Base64.getEncoder().encodeToString(zip));   // 前端转 Blob 下载
        return ctx.ok(result);
    }

    /**
     * 找第一条阻断级（ERROR）违规，返回给用户看的文字；没有则返回 null。
     *
     * <p><b>只看脚本版规则</b>（{@code script_mode=1}）——配置版的 {@code main.groovy}
     * 是平台自己生成的模板，天然合规。</p>
     */
    private static String firstBlockingViolation(ScriptContext ctx, List<Map<String, Object>> rows,
            String language) {
        List<MockScriptCheck.Rule> rules = MockScriptCheck.rulesOf(key -> configValue(ctx, key));
        for (Map<String, Object> row : rows) {
            if (number(row.get("scriptMode")) != 1) {
                continue;
            }
            Object body = row.get("scriptBody");
            if (body == null || String.valueOf(body).isBlank()) {
                continue;
            }
            for (MockScriptCheck.Violation violation
                    : MockScriptCheck.check(String.valueOf(body), language, rules)) {
                if (violation.blocking()) {
                    String where = violation.line > 0 ? "（第 " + violation.line + " 行）" : "";
                    return violation.code + "：" + violation.reason + where
                            + "（交易：" + text(row.get("name")) + "）";
                }
            }
        }
        return null;
    }

    /**
     * 读一个平台基础配置值（取不到回 null）。
     *
     * <p>与 {@code MockRuleHandler} 同一条 SQL key——**一处定义**（SQL 目录里）。
     * 表不存在时也回落内置规则（插件单测只建自己的表）。</p>
     */
    private static String configValue(ScriptContext ctx, String key) {
        try {
            Map<String, Object> row = ctx.db.one(ctx.sql("mock.config.value"), List.of(key));
            if (row == null || row.get("value") == null) {
                return null;
            }
            String value = row.get("value").toString().trim();
            return value.isEmpty() ? null : value;
        } catch (RuntimeException ignored) {
            // 取不到配置（含表不存在）→ 用内置兜底规则
            return null;
        }
    }

    /**
     * 生成交易组 zip：根层 = 各交易目录（`<交易名>/transaction.yaml` + `main.groovy`）。
     *
     * <p>**双模式分叉（S-93a）**：`script_mode=1` 的规则——`main.groovy` 就是用户脚本
     * `script_body` **原样**（yaml 的 method/path 仍从规则列取——声明与实现分离，正是
     * disguiser 的结构）；配置版照旧从三板斧生成模板。脚本是用户/AI 写的，平台不执行、
     * 只透传（保存时做过「有 execute 定义」的结构自检）。</p>
     */
    private static byte[] buildZip(List<Map<String, Object>> rows) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(out, StandardCharsets.UTF_8)) {
            int index = 0;
            for (Map<String, Object> row : rows) {
                index++;
                String dirName = text(row.get("name"));
                String dir = sanitize(dirName == null ? "txn" + index : dirName);
                String method = text(row.get("method")) == null ? "GET" : text(row.get("method")).toUpperCase();
                String path = text(row.get("path"));
                boolean scripted = number(row.get("scriptMode")) == 1
                        && row.get("scriptBody") != null && !String.valueOf(row.get("scriptBody")).isBlank();
                entry(zip, dir + "/transaction.yaml",
                        "method: " + method + "\npath: " + path + "\nmain: main.groovy\nentry: execute\n");
                if (scripted) {
                    entry(zip, dir + "/main.groovy", String.valueOf(row.get("scriptBody")));
                } else {
                    int status = row.get("respStatus") instanceof Number ? ((Number) row.get("respStatus")).intValue() : 200;
                    int delay = row.get("delayMs") instanceof Number ? ((Number) row.get("delayMs")).intValue() : 0;
                    String respBody = text(row.get("respBody")) == null ? "{}" : text(row.get("respBody"));
                    entry(zip, dir + "/main.groovy", groovy(status, delay, respBody));
                }
            }
        }
        return out.toByteArray();
    }

    private static int number(Object value) {
        return value instanceof Number ? ((Number) value).intValue() : 0;
    }

    private static String groovy(int status, int delayMs, String respBody) {
        StringBuilder script = new StringBuilder("void execute(request, response) {\n");
        if (delayMs > 0) {
            script.append("    Thread.sleep(").append(delayMs).append(")\n");
        }
        script.append("    response.status(").append(status)
                .append(").body('").append(escape(respBody)).append("')\n");
        script.append("}\n");
        return script.toString();
    }

    /** 写一个 zip 条目（UTF-8）。**包内共用**：OpenRestyTxnPackage 也走它（一处定义）。 */
    static void entry(ZipOutputStream zip, String name, String content) throws Exception {
        zip.putNextEntry(new ZipEntry(name));
        zip.write(content.getBytes(StandardCharsets.UTF_8));
        zip.closeEntry();
    }

    /** 转义成 Groovy 单引号字面量：反斜杠 / 单引号 / 换行。 */
    private static String escape(String value) {
        return value.replace("\\", "\\\\").replace("'", "\\'").replace("\r", "").replace("\n", "\\n");
    }

    /**
     * 目录名白名单（交易目录名进 zip 路径，须干净）：只留字母数字下划线连字符与中日韩文字，
     * 其余（路径分隔符、控制字符等危险字符）一律转下划线。实例名多为中文（S-85 四字命名），不能剔。
     */
    static String sanitize(String value) {
        String text = value.replaceAll("[^\\p{L}\\p{N}_-]+", "_");
        return text.isEmpty() ? "txn" : text;
    }

    private static String text(Object value) {
        return value == null || value.toString().trim().isEmpty() ? null : value.toString().trim();
    }
}

package com.bb_docs.hermitix.orbit.mock;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * **挡板运行时**（S-234 P3）——「一种挡板实现」的显式数据。
 *
 * <p><b>为什么要有它</b>：此前「实现」这个概念**只活在代码里**——
 * disguiser 的协议常量（{@code --mode=httpServer} / {@code 11000} / {@code scripts/httpServer} /
 * {@code disguise.out} / {@code mock-{port}} / {@code hermitix-orbit-agent}）固化在
 * <b>ops 插件的 Java 常量</b>（{@code OpsActionHandler.seedBuiltinActions}），
 * 打包格式与 IDE 虚拟文件名固化在 mock 插件的代码里（{@code MockTxnPackage} / {@code ideTypes}）。
 * ⇒ 「换一种挡板实现」要**改两个插件的代码**，且两边对协议的认知必须**手工对齐**——
 * 漏一处就是「打包出来运行时认不出」这类静默失败。</p>
 *
 * <p><b>这张表就是那个缺失的维度</b>（S-182 提了很久、一直缺的就是它）：一行 = 一种实现。
 * <b>ops 侧按 key 读它</b>（同它读 {@code artifact.*} 的既有范式）来拼装内置动作的参数默认值
 * ⇒ <b>ops 不再写死任何实现协议</b>。</p>
 *
 * <p><b>边界：只放「平台需要知道、且换个实现就会不同」的东西</b>——
 * 部署形态 / 包形态 / 制品分类 / 脚本语言 / IDE 文件集 / 参数默认值 / 默认端口 / 容器镜像与端口。
 * <b>不放</b>实现内部的文件结构细节（那是命令模板与打包器的事）。</p>
 *
 * @author aspinacher
 * @since 2026-11-10
 */
public class MockRuntimeHandler implements ApiHandler {

    /** 内置实现的稳定键。**唯一一处**「内置实现叫什么」的定义。 */
    public static final String DEFAULT_RUNTIME = "disguiser";

    /**
     * 第二运行时（OpenResty + Lua，S-182 P1）的稳定键：打包分发与闸门语言分发按它选分支
     * （40 册 §二 三分发点）。与 {@link #DEFAULT_RUNTIME} 同段——「内置实现叫什么」的唯一一处。
     */
    public static final String OPENRESTY_RUNTIME = "openresty";

    @Override
    public Object handle(ScriptContext ctx) {
        String method = ctx.request.method == null ? "GET" : ctx.request.method.toUpperCase();
        if (!"GET".equals(method)) {
            return ctx.error(405, "方法不支持");
        }
        seedBuiltins(ctx);
        return ctx.ok(ctx.db.list(ctx.sql("mock.runtime.list")));
    }

    /**
     * 内置运行时种子（**按 code 幂等**）。
     *
     * <p><b>为什么参数默认值放这里</b>：{@code --mode=httpServer}、容器内端口、热加载目录、
     * 日志文件名、容器名前缀……这些**是实现的属性**，不是动作的属性——同一个实现的所有动作
     * 都要用同一份。放成 JSON ⇒ <b>加一种实现不必改表结构</b>
     * （照 {@code perf_engine.capabilities} 的做法）。</p>
     *
     * <p><b>按名幂等、用户改过的不覆盖</b>：与设备类型 / 解释器 / 引擎同一范式。</p>
     */
    private static void seedBuiltins(ScriptContext ctx) {
        // ⚠️ **判据是 count 的值，不是「有没有行」**：`select count(1) as c` **总是返回一行**
        // （count=0 时也返回 {c:0}）⇒ 用 `!= null` 判断会**永远为真** ⇒ 种子压根不执行。
        // （这条坑本仓已有同款：S-203 的「删光即复活」就是 count 判据写错。）
        // **按 code 各判各的幂等**（S-182 P1 起内置实现有两行）：此前「查 disguiser 一个码
        // 就整体 return」——后加的种子在「disguiser 已在」的存量库上**永远种不进去**。
        // 故拆成各查各码；count 判据（上面的坑）收进 runtimeMissing 一处。
        if (runtimeMissing(ctx, DEFAULT_RUNTIME)) {
            seedDisguiser(ctx);
        }
        if (runtimeMissing(ctx, OPENRESTY_RUNTIME)) {
            seedOpenresty(ctx);
        }
    }

    /** 按码判「没有这一行」（**判据是 count 的值**，坑见 seedBuiltins 注释）：用户改过的不覆盖。 */
    private static boolean runtimeMissing(ScriptContext ctx, String code) {
        Map<String, Object> exists = ctx.db.one(ctx.sql("mock.runtime.existsCode"), Arrays.asList(code));
        return exists == null || asLong(exists.get("c")) == 0;
    }

    /**
     * 内置默认实现（disguiser）种子——值与 S-234 P3 交付时**逐字一致**（只挪进独立方法，一字不动）。
     */
    private static void seedDisguiser(ScriptContext ctx) {
        String now = ctx.now();

        // **参数默认值**：这些值此前逐字写在 ops 的动作模板里 ⇒ 换实现要改代码。
        // 现在它们是数据：ops 读这张表拼模板，新增实现只加一行。
        String paramDefaults = "{"
                + "\"mode\":\"httpServer\","           // 进程式启动参数（java -jar {jar} --mode={mode}）
                + "\"scriptDir\":\"scripts/httpServer\"," // 热加载目录（运行时 5s 扫这个目录）
                + "\"logFile\":\"disguise.out\","       // 启动日志落哪
                + "\"containerName\":\"mock\","        // 容器名前缀（容器形态用 {containerName}-{port}）
                + "\"containerPort\":11000"             // 容器内端口（宿主机端口 → 容器内端口）
                + "}";
        // **IDE 虚拟文件集**：此前写死在 `ideTypes.ts`（main.groovy / transaction.yaml）。
        String files = "["
                + "{\"name\":\"transaction.yaml\",\"kind\":\"meta\",\"language\":\"yaml\"},"
                + "{\"name\":\"main.groovy\",\"kind\":\"script\",\"language\":\"java\"}"
                + "]";
        ctx.db.insert(ctx.sql("mock.runtime.insertBuiltin"), Arrays.asList(
                DEFAULT_RUNTIME,
                "disguiser",
                "CONTAINER",
                "jar",
                "MOCK",
                "groovy",
                files,
                paramDefaults,
                11000,
                "hermitix-orbit-agent",
                11000,
                "内置实现（外部项目 disguiser）：交易规则打成 zip 投放到 scripts/httpServer/，运行时 5s 热加载",
                now, now));
    }

    /**
     * 第二运行时（OpenResty + Lua）种子（S-182 P1，40 册 §3.1 表）：
     * package_kind=archive（conf+lua 压缩包，OpenResty 无 jar）、script_language=lua、
     * files 带 **scope 扩展**（nginx.conf=instance 实例级、{txn}.lua=txn 交易级——{txn} 占位符
     * 按交易名渲染，IDE 标签与打包落盘同一规则）、port_default=8080（宿主映射端口缺省）、
     * 镜像 openresty/openresty:alpine（经 S-239 镜像源机制拉取）。
     */
    private static void seedOpenresty(ScriptContext ctx) {
        String now = ctx.now();
        // **参数默认值**：动作模板占位符兜底（既有机制）。**镜像不进这里**——{image} 兜底取
        // container_image 列（一处真源，40 册 §5）。
        String paramDefaults = "{"
                + "\"containerName\":\"mock\","        // 容器名前缀（容器形态用 {containerName}-{port}）
                + "\"containerPort\":80,"               // 容器内端口（OpenResty 默认 HTTP 口）
                + "\"confDir\":\"conf\","               // nginx.conf 落盘目录（对齐官方布局）
                + "\"luaDir\":\"lua\""                  // lua 交易脚本落盘目录
                + "}";
        // **IDE 虚拟文件集**（files JSON 两条数据格式扩展，向后兼容——disguiser 行零改动）：
        // scope：txn=交易级（每交易一份）/ instance=实例级（每实例一份，nginx.conf）；
        // {txn} 占位符：script 文件名按交易名落盘（如 lua/下单查询.lua）。
        String files = "["
                + "{\"name\":\"nginx.conf\",\"kind\":\"meta\",\"language\":\"ini\",\"scope\":\"instance\"},"
                + "{\"name\":\"{txn}.lua\",\"kind\":\"script\",\"language\":\"lua\"}"
                + "]";
        ctx.db.insert(ctx.sql("mock.runtime.insertBuiltin"), Arrays.asList(
                OPENRESTY_RUNTIME,
                "OpenResty",
                "CONTAINER",
                "archive",
                "MOCK",
                "lua",
                files,
                paramDefaults,
                8080,
                "openresty/openresty:alpine",
                80,
                "第二运行时（OpenResty + Lua，S-182）：交易规则打成 conf/ + lua/ 结构 zip；nginx.conf 是实例级文件（mock_instance.conf_body），改 conf/lua 靠下发 reload 热加载",
                now, now));
    }

    /**
     * 实例**生效的脚本语言**（S-182 P1 闸门分发，40 册 §八）：保存（{@link MockRuleHandler}）与
     * 打包（{@link MockTxnPackage}）双闸按它给 {@link MockScriptCheck} 传语言——此前两处写死
     * {@code "groovy"}，OpenResty 的 lua 会被契约规则误拦。
     *
     * <p>回落口径（**disguiser 实例行为不变**）：实例不存在 / runtime_code 空（= 内置默认
     * disguiser）/ runtime 行没了 / 语句或表不在（单测库）——一律 {@code groovy}。</p>
     */
    static String scriptLanguageOfInstance(ScriptContext ctx, long instanceId) {
        try {
            Map<String, Object> row = ctx.db.one(ctx.sql("mock.instance.scriptLanguage"), Arrays.asList(instanceId));
            String language = row == null || row.get("scriptLanguage") == null
                    ? null : row.get("scriptLanguage").toString().trim();
            return language == null || language.isEmpty()
                    ? "groovy" : language.toLowerCase(java.util.Locale.ROOT);
        } catch (RuntimeException ignored) {
            // 表/语句不在（单测库）→ 内置默认
            return "groovy";
        }
    }

    /** 取 long 值（非数字 / null ⇒ 0）。 */
    private static long asLong(Object value) {
        return value instanceof Number number ? number.longValue() : 0L;
    }
}

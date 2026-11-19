package com.bb_docs.hermitix.mock.server.testing;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * 交易目录的测试夹具：在 {@code <group>/<txName>/} 下写 transaction.yaml 与 main.groovy。
 *
 * <p>为什么抽出来：{@code writeTx(root, group, txName, yaml)} 这套骨架
 * （建目录 → 写 yaml → 写一个空实现 main.groovy）曾在 **5 个测试类**里各写一份且逐字相同。
 *
 * <p><b>为什么只有一个方法、而其它 10 处 writeTx 变体没并进来</b>：2026-11-10 全量核对
 * 发现 writeTx 家族共 18 处、按方法体归一化后是 **12 类**——多数变体的差别在
 * "transaction.yaml 的内容怎么来"（模板拼 path / 模板拼 destination / 带 port / 带 method+path /
 * 干脆多写一个 groovy……）。那些不是同义重复，是**不同参数的原语**，
 * 强行合并会丢信息（同 zipGroup 的教训：按名字合并会毁掉差异）。
 * 故这里只收"调用方给完整 yaml"这一种；其余变体若要收敛，见
 * 《10-测试框架重构方案》里的 writeTx 提案——它需要先设计统一的 yaml 模板机制。
 */
public final class TxFixtures {

    private TxFixtures() {
    }

    /**
     * 写一个最小可用的交易目录：yaml 由调用方给，groovy 给一个空实现。
     *
     * <p>groovy 固定为 {@code void execute(a, b) {}}：多数路由/索引类测试只关心
     * **交易被注册**，不关心脚本行为——真要让脚本做事时调用方通常会改用别的夹具。
     *
     * <p>⚠ **不要**为「GET + path」再加重载：那与此方法签名完全相同
     * （{@code (Path, String, String, String)}，Java 不允许仅参数名不同的重载，
     * 实测编译报错）。需要那种形态时，让调用方自己拼那四行 yaml 再传进来——
     * 拼装模板只有 3 个测试类在写，重复度还不够格占一个 API 名字。
     */
    public static void writeTx(Path root, String group, String txName,
                               String yaml) throws IOException {
        Path txDir = root.resolve(group).resolve(txName);
        Files.createDirectories(txDir);
        Files.writeString(txDir.resolve("transaction.yaml"), yaml);
        Files.writeString(txDir.resolve("main.groovy"), "void execute(a, b) {}\n");
    }

    /**
     * 按 {@code method} + {@code path} 生成 transaction.yaml 的便利函数。
     *
     * <p>给那 3 个「自己拼四行 yaml」的测试类用——它们是独立函数而非
     * {@link #writeTx} 的重载（签名冲突，见上）。
     *
     * @return 可直接传给 {@link #writeTx} 的 yaml 文本
     */
    public static String getYaml(String method, String path) {
        return """
            method: %s
            path: %s
            main: main.groovy
            entry: execute
            """.formatted(method, path);
    }

    /**
     * 开始描述一个交易目录（**未落盘**），字段随设随有，{@link TxBuilder#write()} 才落盘。
     *
     * <p>为什么用 builder 而不是重载：剩余 10 处 writeTx 变体的差别全在 yaml 字段组合
     * （method/path、port、destination、自带 groovy、混合字段……），
     * 而 Java **不允许仅参数名不同的重载**——第 5 波实测栽过
     * （{@code writeTx(root,g,tx,String yaml)} 与 {@code (… String path)} 同签名，
     * 编译报"已定义方法"）。用 builder 可覆盖全部组合而不必预定义排列。
     *
     * <p>用法：
     * <pre>{@code
     * TxFixtures.tx(root, "g", "ping")
     *     .method("GET").path("/api/ping")
     *     .write();                              // 返回交易目录 Path，供断言
     *
     * TxFixtures.tx(root, "g", "tcp1")
     *     .port(19010)
     *     .script("void execute(a,b) { resp.setPayloadText(p) }")
     *     .write();
     * }</pre>
     */
    public static TxBuilder tx(Path root, String group, String txName) {
        return new TxBuilder(root, group, txName);
    }

    /** 未落盘的交易描述；{@link #write()} 才建目录并写文件。 */
    public static final class TxBuilder {
        private final Path txDir;
        private String method;
        private String path;
        private String destination;
        private Integer port;
        private String script;
        private String extra;

        private TxBuilder(Path root, String group, String txName) {
            this.txDir = root.resolve(group).resolve(txName);
        }

        public TxBuilder method(String m) { this.method = m; return this; }
        public TxBuilder path(String p) { this.path = p; return this; }
        public TxBuilder destination(String d) { this.destination = d; return this; }
        public TxBuilder port(int p) { this.port = p; return this; }

        /** 自带 groovy 正文；不设则用默认空实现 {@code void execute(a, b) {}}。 */
        public TxBuilder script(String s) { this.script = s; return this; }

        /**
         * 附加**额外的 yaml 行**（逃生口）。
         *
         * <p>为什么需要它：有些交易的 yaml 带 builder 不认识的结构化字段
         * （TCP 的 {@code codec: {type, config}}、proxy 的 {@code upstream: {...}} /
         * {@code record: {...}}）。builder 不该去猜这些结构——那会变成万能 yaml 构造器。
         * 需要时调用方直接把那几行按 yaml 缩进退进来，builder 只负责把它们拼在尾部。
         *
         * <p>用法：
         * <pre>{@code
         * TxFixtures.tx(root, "g", "tcp1").port(19010)
         *     .yamlLines("""
         *         codec:
         *           type: length-prefixed
         *           config:
         *             lengthFieldLength: 2
         *         """)
         *     .write();
         * }</pre>
         */
        public TxBuilder yamlLines(String extra) { this.extra = extra; return this; }

        /**
         * 落盘：建目录、写 transaction.yaml、写 main.groovy。
         *
         * @return 交易目录的 Path（便于调用方断言"目录/文件在不在"）
         */
        public Path write() throws IOException {
            Files.createDirectories(txDir);
            StringBuilder y = new StringBuilder();
            if (method != null)     { y.append("method: ").append(method).append('\n'); }
            if (path != null)       { y.append("path: ").append(path).append('\n'); }
            if (destination != null){ y.append("destination: ").append(destination).append('\n'); }
            if (port != null)       { y.append("port: ").append(port).append('\n'); }
            y.append("main: main.groovy\n");
            y.append("entry: execute\n");
            if (extra != null)      { y.append(extra.stripTrailing()).append('\n'); }
            Files.writeString(txDir.resolve("transaction.yaml"), y.toString());
            Files.writeString(txDir.resolve("main.groovy"),
                script != null ? script : "void execute(a, b) {}\n");
            return txDir;
        }
    }
}

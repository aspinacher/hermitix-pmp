package com.bb_docs.hermitix.seed.service;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * 插件骨架生成（见 docs/06 §10）：产出一份可直接开工的插件工程——
 * {@code plugin.json} + 入口类源码 + 说明。
 */
public final class PluginScaffold {

    public record Result(Path dir, String entrypoint, List<Path> files) {
        public Result {
            files = List.copyOf(files);
        }
    }

    private PluginScaffold() {
    }

    /**
     * @param type {@code generator} 或 {@code sink}
     */
    public static Result create(Path dir, String id, String name, String type) {
        String kind = type == null ? "generator" : type.toLowerCase();
        boolean isSink = kind.equals("sink");
        if (!isSink && !kind.equals("generator")) {
            throw new IllegalArgumentException("插件类型只支持 generator / sink：" + type);
        }

        requireValidPluginId(id);

        String packageName = id;
        String simpleName = capitalize(lastSegment(id)) + (isSink ? "Sink" : "Generator");
        String entrypoint = packageName + "." + simpleName;

        String descriptor = "{\n"
                + "  \"id\": \"" + jsonEscape(id) + "\",\n"
                + "  \"name\": \"" + jsonEscape(name) + "\",\n"
                + "  \"version\": \"1.0.0\",\n"
                + "  \"hermitix-seedApi\": \"1.x\",\n"
                + "  \"provides\": [\"" + kind + "\"],\n"
                + "  \"entrypoints\": [\"" + entrypoint + "\"]\n"
                + "}\n";

        Path sourceFile = dir.resolve("src/main/java").resolve(packageName.replace('.', '/'))
                .resolve(simpleName + ".java");
        List<Path> files = new ArrayList<>();
        try {
            Files.createDirectories(sourceFile.getParent());
            Files.writeString(dir.resolve("plugin.json"), descriptor, StandardCharsets.UTF_8);
            files.add(dir.resolve("plugin.json"));
            Files.writeString(sourceFile, isSink ? sinkSource(packageName, simpleName, name)
                    : generatorSource(packageName, simpleName, name), StandardCharsets.UTF_8);
            files.add(sourceFile);
            Path readme = dir.resolve("README.md");
            Files.writeString(readme, readme(name, kind), StandardCharsets.UTF_8);
            files.add(readme);
        } catch (IOException e) {
            throw new UncheckedIOException("生成插件骨架失败：" + dir, e);
        }
        return new Result(dir, entrypoint, files);
    }

    private static String generatorSource(String packageName, String className, String name) {
        return "package " + packageName + ";\n\n"
                + "import com.bb_docs.hermitix.seed.spi.GenContext;\n"
                + "import com.bb_docs.hermitix.seed.spi.Generator;\n"
                + "import com.bb_docs.hermitix.seed.spi.model.Value;\n\n"
                + "/** " + name + "：由 hermitix-seed 插件骨架生成，请实现取值逻辑。 */\n"
                + "public final class " + className + " implements Generator {\n\n"
                + "    @Override\n"
                + "    public String type() {\n"
                + "        return \"" + typeId(className) + "\";\n"
                + "    }\n\n"
                + "    @Override\n"
                + "    public Value generate(GenContext ctx) {\n"
                + "        // 必须是纯函数：(行号, 已算字段, 参数, 种子) → 值（见 docs/11 §4）\n"
                + "        // 需要随机时用 ctx.rng()，不要用 Math.random()\n"
                + "        return Value.of(\"示例值\" + ctx.rowIndex());\n"
                + "    }\n"
                + "}\n";
    }

    private static String sinkSource(String packageName, String className, String name) {
        return "package " + packageName + ";\n\n"
                + "import com.bb_docs.hermitix.seed.spi.RowData;\n"
                + "import com.bb_docs.hermitix.seed.spi.Sink;\n"
                + "import com.bb_docs.hermitix.seed.spi.SinkContext;\n\n"
                + "/** " + name + "：由 hermitix-seed 插件骨架生成，请实现落盘逻辑。 */\n"
                + "public final class " + className + " implements Sink {\n\n"
                + "    @Override\n"
                + "    public String type() {\n"
                + "        return \"" + typeId(className) + "\";\n"
                + "    }\n\n"
                + "    @Override\n"
                + "    public void open(SinkContext ctx) {\n"
                + "        // 建文件/建连接；ctx.target() 已按命名模板展开\n"
                + "    }\n\n"
                + "    @Override\n"
                + "    public void write(RowData row) {\n"
                + "        // 逐行落盘\n"
                + "    }\n\n"
                + "    @Override\n"
                + "    public void close() {\n"
                + "        // 写文件尾、提交事务、关闭资源\n"
                + "    }\n"
                + "}\n";
    }

    private static String readme(String name, String kind) {
        boolean isSink = "sink".equals(kind);
        return "# " + name + "\n\n"
                + "hermitix-seed 插件骨架（" + kind + "）。\n\n"
                + "## 打包\n\n"
                + "把 `plugin.json` 打进 JAR 的 `META-INF/hermitix/` 下，入口类放在正常位置。\n\n"
                + "## 安装\n\n"
                + "把 JAR 放到工作区的 `.hermitix-seed/plugins/` 或用户目录的 `~/.hermitix-seed/plugins/`，\n"
                + "随后 `hermitix-seed run/preview/check` 会自动加载（见 docs/06 §4）。\n\n"
                + "## 注意\n\n"
                + purityNote(isSink)
                + paramsNote(isSink)
                + "- 通过 SPI 契约测试后再发布（见 docs/13 §6）。\n";
    }

    /**
     * 「生成器必须纯」这句话只对 Generator 成立。
     *
     * <p>早先它对两种插件一律输出——sink 作者读到「必须是纯函数、要用 ctx.rng()」
     * 只会困惑：{@code Sink} 既没有 {@code rng()} 也没有行号。
     */
    /**
     * 「生成器必须纯」这句话只对 Generator 成立。
     *
     * <p>早先它对两种插件一律输出——sink 作者读到「必须是纯函数、要用 ctx.rng()」
     * 只会困惑：{@code Sink} 既没有 {@code rng()} 也没有行号。
     */
    private static String purityNote(boolean isSink) {
        if (isSink) {
            return "- 写盘要**流式逐行**，别把整个实体攒在内存里（测试数据动辄百万行）；\n";
        }
        return "- 生成器必须**纯**：(行号, 已算字段, 参数, 种子) → 值，不要用系统时钟或全局随机；\n"
                + "  需要随机时用 `ctx.rng()`，不要用 `Math.random()`；\n";
    }

    /**
     * {@code params()} 自描述该怎么写，按插件类型给不同说法。
     *
     * <p>早先这里对 generator 与 sink **一律**写「覆盖 params()，GUI/Web 会据此
     * 自动生成表单」。对 Generator 是对的；对 Sink 是**假的**——
     * {@code Sink.params()} 至今没有任何调用方（见 docs/26 §13.1），
     * 输出端参数在界面上根本不可配。照着这句去实现的 sink 作者等于白写，
     * 而且没有任何报错提示他。
     */
    private static String paramsNote(boolean isSink) {
        if (isSink) {
            return "- 输出端参数目前**不在**界面上暴露（`Sink.params()` 尚无消费方，见"
                    + " docs/26 §13.1）；先按 `ctx.options()` 读取即可；\n";
        }
        return "- 可描述自己的参数（覆盖 `params()`），GUI/Web 会据此自动生成表单；\n";
    }

    /**
     * 校验插件 id：它会被原样当成 **Java 包名**。
     *
     * <p>实测 {@code plugin new --id com.acme.my-plugin} 返回 rc=0，
     * 却生成 {@code package com.acme.my-plugin;}——要到编译期才炸
     * （"需要';'"），而用户离真正的病因（id 里不能有连字符）已经很远。
     * 空格、空值、以数字开头同理；中文反而合法（Java 允许 Unicode 包名）。
     */
    private static void requireValidPluginId(String id) {
        if (id == null || id.isBlank()) {
            throw new IllegalArgumentException("插件 id 不能为空（它同时是 Java 包名）");
        }
        for (String segment : id.split(splitOnDot())) {
            if (segment.isEmpty()) {
                throw new IllegalArgumentException("插件 id 含空段：" + id + "（形如 com.example.plugin）");
            }
            if (!Character.isJavaIdentifierStart(segment.charAt(0))) {
                throw new IllegalArgumentException("插件 id 段 [" + segment + "] 不是合法 Java 标识符开头"
                        + "（id 同时是 Java 包名）：" + id);
            }
            for (int i = 1; i < segment.length(); i++) {
                if (!Character.isJavaIdentifierPart(segment.charAt(i))) {
                    throw new IllegalArgumentException("插件 id 含非法字符（id 同时是 Java 包名，"
                            + "只允许字母/数字/_/$）：" + id);
                }
            }
        }
    }

    /**
     * 按点切分包名。单独抽成方法是为了不在源码里写正则字面量——
     * 那个 {\\} 在本仓库多语言协作时已被吃出错好几次。
     */
    private static String splitOnDot() {
        return new String(new char[] {'\\', '.'});
    }

    /**
     * JSON 字面量转义：引号 / 反斜杠 / 控制字符都转掉。
     *
     * <p>实测 {@code --name '我的"插件"'} 会把 descriptor 直接写成**坏 JSON**——
     * 而前面的校验全过了，用户要到装载插件时才撞上。
     */
    private static String jsonEscape(String s) {
        StringBuilder sb = new StringBuilder(s.length() + 8);
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            boolean plain = c > 0x20 && c != '"' && c != '\\';
            sb.append(plain ? String.valueOf(c) : String.format("\\u%04x", (int) c));
        }
        return sb.toString();
    }

    /**
     * 类名 → 脚本里的 {@code type} 标识：{@code TicketGenerator} → {@code ticket}。
     *
     * <p>脚手架原先直接返回**类名**，而内置输出端的 type 都是小写标识
     * （{@code fixed-file}/{@code csv}/{@code jdbc}）；脚本里写类名既难看也与契约不一致。
     */
    private static String typeId(String className) {
        String simple = className;
        if (simple.endsWith("Generator")) {
            simple = simple.substring(0, simple.length() - "Generator".length());
        } else if (simple.endsWith("Sink")) {
            simple = simple.substring(0, simple.length() - "Sink".length());
        }
        if (simple.isEmpty()) {
            return "custom";
        }
        return Character.toLowerCase(simple.charAt(0)) + simple.substring(1);
    }

    private static String lastSegment(String id) {
        int dot = id.lastIndexOf('.');
        return dot < 0 ? id : id.substring(dot + 1);
    }

    private static String capitalize(String s) {
        if (s.isEmpty()) {
            return "My";
        }
        return Character.toUpperCase(s.charAt(0)) + s.substring(1);
    }
}

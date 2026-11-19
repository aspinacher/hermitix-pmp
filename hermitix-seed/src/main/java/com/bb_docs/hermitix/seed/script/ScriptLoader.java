package com.bb_docs.hermitix.seed.script;

import com.bb_docs.hermitix.seed.spi.model.ScriptDef;
import groovy.lang.GroovyClassLoader;
import org.codehaus.groovy.control.CompilerConfiguration;

import java.io.IOException;
import java.io.StringReader;
import java.io.UncheckedIOException;
import java.nio.file.Path;

/**
 * Groovy 造数脚本加载器：编译并执行脚本，得到结构化的 {@link ScriptDef}（见 docs/15）。
 *
 * <p>当前未启用沙箱（见 docs/15 §4），仅用于本地可信脚本；沙箱随 T12 落地。
 */
public final class ScriptLoader {

    private final boolean sandbox;

    /** 默认启用沙箱（见 docs/15 §4）。 */
    public ScriptLoader() {
        this(true);
    }

    public ScriptLoader(boolean sandbox) {
        this.sandbox = sandbox;
    }

    public ScriptDef load(Path scriptFile) {
        CompilerConfiguration config = new CompilerConfiguration();
        config.setScriptBaseClass(HermitScript.class.getName());
        if (sandbox) {
            config.addCompilationCustomizers(new SandboxCustomizer());
        }
        try (GroovyClassLoader loader = new GroovyClassLoader(getClass().getClassLoader(), config)) {
            // 必须自己读文本再交给 parseClass(Reader, ...)：parseClass(File) 内部按
            // **平台默认编码**读文件，-Dfile.encoding=UTF-8 管不到它。
            // 实测 GBK 脚本被解成 U+FFFD（客户 -> U+FFFD U+037B U+FFFD），
            // 于是「脚本里没有实体：客户」——而脚本里明明有；更糟的是字段名、
            // 字典名、输出路径里的中文全会变成替换字符，静默写进产物。
            // 故按探测出的编码读（UTF-8 优先，见 TextReader.CANDIDATES）。
            com.bb_docs.hermitix.seed.infer.TextReader.Raw raw;
            try {
                raw = com.bb_docs.hermitix.seed.infer.TextReader.readRaw(scriptFile);
            } catch (RuntimeException e) {
                throw new UncheckedIOException("无法读取脚本文件：" + scriptFile
                        + "（已按 UTF-8/GBK/GB18030 探测编码）",
                        new IOException(e.getMessage(), e));
            }
            Class<?> clazz = loader.parseClass(
                    new StringReader(ensureTrailingNewline(raw.text())), scriptFile.toString());
            HermitScript script = (HermitScript) clazz.getDeclaredConstructor().newInstance();
            script.setScriptName(nameOf(scriptFile));
            script.run();
            return script.toScriptDef();
        } catch (IOException e) {
            throw new UncheckedIOException("无法读取脚本文件：" + scriptFile, e);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("无法实例化脚本：" + scriptFile, e);
        }
    }

    /**
     * 补一个结尾换行：Groovy 解析以换行结尾的源码更稳，避免末行被吞。
     *
     * <p>只在不缺时才补——原本就有换行的文件不额外加，保证同一份源码
     * 无论从文件读还是从字符串读，编译结果一致。
     */
    private static String ensureTrailingNewline(String text) {
        if (text.isEmpty() || text.endsWith("\n")) {
            return text;
        }
        return text + "\n";
    }

    private static String nameOf(Path file) {
        String name = file.getFileName().toString();
        int dot = name.lastIndexOf('.');
        return dot > 0 ? name.substring(0, dot) : name;
    }
}

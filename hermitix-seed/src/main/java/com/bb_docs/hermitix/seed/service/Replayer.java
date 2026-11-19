package com.bb_docs.hermitix.seed.service;

import com.bb_docs.hermitix.seed.kernel.GeneratorRegistry;
import com.bb_docs.hermitix.seed.kernel.SinkRegistry;
import com.bb_docs.hermitix.seed.script.ScriptLoader;
import com.bb_docs.hermitix.seed.spi.model.ScriptDef;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * 按运行清单复现（见 docs/05 §6）：用清单里的「脚本 + 参数 + 种子」重跑，
 * 并比对产出内容的校验和是否一致。
 */
public final class Replayer {

    public record Report(boolean ok, Path outputDir, List<String> notes) {
        public Report {
            notes = List.copyOf(notes);
        }
    }

    private final GeneratorRegistry generators;
    private final SinkRegistry sinks;

    public Replayer(GeneratorRegistry generators, SinkRegistry sinks) {
        this.generators = generators;
        this.sinks = sinks;
    }

    /**
     * 复现，工作区取**当前目录**。
     *
     * <p>只适用于「清单脚本就在当前目录树下」的常见情形。批次是在别处生成时，
     * 会得到带明确建议的越界提示（直接告诉该传哪个 {@code -w}），照它补参数即可。
     */
    public Report replay(Path batchDir, Path outputRoot) {
        return replay(batchDir, outputRoot, null);
    }

    /**
     * 按运行清单复现（见 docs/05 §6）：用清单里的「脚本 + 参数 + 种子」重跑，
     * 并比对产出内容的校验和是否一致。
     *
     * <p>清单里记录的脚本路径会**先做工作区包含校验**再加载：manifest.json 与产物一样
     * 是可以被改的，若不校验，一个被篡改的清单指向任意路径就会被原样执行——
     * 那让「复现」变成「按 whoever 改过清单的人指定的脚本跑」。
     *
     * <p>这里的包含校验必须相对于**用户显式给出的工作区**。早先想让「不带 {@code -w}」
     * 时自动用清单脚本所在目录当工作区，实测那是**错的设计**：工作区若由被校验的路径
     * 自身推导，校验就永远通过——相当于没有校验。所以 {@code -w} 未给时退回当前目录，
     * 并给出明确的越界提示，指引用户补 {@code -w}。
     *
     * <p>注意：配置（{@code hermitix-seed.yaml}）仍按**清单脚本所在目录**加载——配置的归属
     * 与安全边界是两件事，混在一起会让合法用法全被挡住。
     */
    public Report replay(Path batchDir, Path outputRoot, Path workspace) {
        ManifestReader.Data data = ManifestReader.read(batchDir.resolve("manifest.json"));
        if (data.script() == null || data.script().isBlank()) {
            throw new IllegalArgumentException("清单未记录脚本路径，无法复现");
        }
        Path declared = Path.of(data.script());
        Path configRoot = declared.getParent() == null ? Path.of(".") : declared.getParent();
        // 未指定 -w 时退回当前目录。**不要**改成「取清单脚本自身所在目录」：
        // 边界若由被校验的数据推导，isUnder(script, dirname(script)) 恒为真，
        // 这道防篡改的校验就报废了（此前已评估并否决过该方案）。
        Path boundary = workspace == null ? Path.of(".") : workspace;
        Path scriptFile;
        try {
            scriptFile = withinWorkspace(declared, boundary);
        } catch (IOException e) {
            throw new UncheckedIOException("无法解析清单里的脚本路径：" + data.script(), e);
        }
        WorkspaceConfig config = WorkspaceConfig.load(configRoot);
        ScriptDef def = config.apply(new ScriptLoader().load(scriptFile));
        RunResult result = new RunService(generators, sinks).run(def,
                new RunOptions(data.params(), data.seed(), outputRoot, null, frozenTimeOf(data),
                        scriptFile.toString(), null, config.defaultEncoding()));

        List<String> expected = data.entries().stream()
                .map(e -> e.sha256().toLowerCase(Locale.ROOT)).sorted().toList();
        List<String> actual = result.files().stream().map(Checksums::sha256).sorted().toList();
        boolean ok = expected.equals(actual);

        List<String> notes = new ArrayList<>();
        notes.add("原清单文件数 " + expected.size() + "，复现文件数 " + actual.size());
        // 两边都是 0 个文件时，"复现一致"这句话是**空的**——没有任何东西被比对过。
        // 纯数据库输出端就是这样：jdbc 不落文件，artifacts() 返回空，
        // manifest 的 files 是 []，于是 expected/actual 两个空列表天然"相等"。
        // 数据确实被重新插入过，但**没有任何环节核对过它**——必须说出来，
        // 否则用户会把"复现一致"当成"已验证"。
        if (expected.isEmpty() && actual.isEmpty()) {
            notes.add("本批次没有可复现比对的产物（清单与复现都是 0 个文件），"
                    + "「复现一致」只是指没有文件层面的差异；"
                    + "若是数据库输出端，行数据未被逐条核对（jdbc 不落文件，"
                    + "核对需另跑 SQL 比对）");
        }
        notes.addAll(nameMismatchNotes(data, result));
        if (!ok) {
            notes.add("内容校验和不一致（同种子下应完全一致，请检查脚本/依赖版本是否变动）");
        }
        return new Report(ok, result.batchDir(), notes);
    }

    /**
     * **文件名校对**：清单与复现产物的名字不一致时说出来。
     *
     * <p>只报，不算失败。原因是名字的差异**不必然代表有问题**：
     * 产物名由 {@code output} 的 {@code path} 模板渲染，其中 {@code {date}/{time}/{datetime}}
     * 取决于当时时刻，而清单里**没有记当时的时刻**（只记了 {@code runId}，
     * 它嵌的随机十六位也无法还原）。所以跨天复现同一批次，名字天生可能不同。
     *
     * <p>但**一个字的差都不能不提**：实测把清单里的 {@code name} 改掉（sha256 未动），
     * 复现照样报「复现一致」退出码 0——而 {@code verify} 对同一份改动报两条不通过。
     * 同一个篡改，一个工具看见、另一个看不见，这不是能力差异而是**该说的没说**。
     * 故：名字对得上就一个字不加；对不上就把两边的名字都列出来，
     * 让人自己判断是跨天了还是清单被改过（后者该用 {@code verify}）。
     */
    private static LocalDateTime frozenTimeOf(ManifestReader.Data data) {
        if (data.generatedAt() == null || data.generatedAt().isBlank()) {
            return LocalDateTime.now();
        }
        try {
            return LocalDateTime.parse(data.generatedAt());
        } catch (RuntimeException e) {
            return LocalDateTime.now();
        }
    }

    private static List<String> nameMismatchNotes(ManifestReader.Data data, RunResult result) {
        List<String> wanted = data.entries().stream().map(ManifestReader.Entry::name)
                .sorted().toList();
        List<String> got = result.files().stream()
                .map(f -> f.getFileName().toString()).sorted().toList();
        if (wanted.equals(got)) {
            return List.of();
        }
        return List.of("文件名校对不一致：清单记 " + wanted + "，复现得到 " + got
                + "（跨天复现属正常；若是清单被改过，可用 verify 核对）");
    }

    /**
     * 校验脚本路径落在工作区内。
     *
     * <p>两个坑：① 清单里的路径可能是在**别的机器**上记录的，不能简单要求是相对路径；
     * ② Windows 上路径大小写不敏感、且 {@code Path.toString()} 可能记成 8.3 短名
     * （{@code ASPINA~1} vs {@code aspinacher}）——按字符串 {@code startsWith} 会把
     * 合法路径误判为越界。故先取两边的**真实路径**（解析符号链接与短名）再比较，
     * 并按大小写不敏感比对。
     */
    private static Path withinWorkspace(Path script, Path workspace) throws IOException {
        Path base = workspace.toAbsolutePath().toRealPath();
        Path resolved = (script.isAbsolute() ? script : base.resolve(script)).normalize();
        Path actual = Files.exists(resolved) ? resolved.toRealPath() : resolved.toAbsolutePath().normalize();
        if (!isUnder(actual, base)) {
            // 必须把「该传什么 -w」直接说出来：这句话是用户唯一的出路，
            // 而此前只说「越出工作区」，用户还得自己去猜脚本在哪个目录。
            Path parent = actual.getParent();
            String hint = parent == null ? "" : "；若确认脚本可信，请加 -w " + parent;
            throw new IllegalArgumentException("清单记录的脚本越出工作区：" + script
                    + "（当前边界 " + base + "；manifest.json 可能被改过，复现只加载工作区内的脚本）"
                    + hint);
        }
        if (!Files.isRegularFile(actual)) {
            throw new IllegalArgumentException("清单记录的脚本不存在：" + script);
        }
        return actual;
    }

    /** 大小写不敏感地判断 {@code path} 是否在 {@code base} 之内（Windows 路径语义）。 */
    private static boolean isUnder(Path path, Path base) {
        String p = path.toString();
        String b = base.toString();
        if (p.equalsIgnoreCase(b)) {
            return b.equalsIgnoreCase(p);
        }
        return p.toLowerCase(Locale.ROOT).startsWith(b.toLowerCase(Locale.ROOT)
                + java.io.File.separator);
    }
}

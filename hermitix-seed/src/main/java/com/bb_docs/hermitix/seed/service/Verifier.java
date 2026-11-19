package com.bb_docs.hermitix.seed.service;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static java.util.Comparator.comparing;

/** 产物核验：按清单重算校验和并比对（见 docs/05 §6）。 */
public final class Verifier {

    private static final String MANIFEST = "manifest.json";

    public record FileResult(String name, boolean ok, String detail) {
    }

    public record Report(boolean ok, List<FileResult> results) {
        public Report {
            results = List.copyOf(results);
        }
    }

    private Verifier() {
    }

    /**
     * 核验一个批次目录。
     *
     * <p>除逐文件比对外，还要检查**磁盘上多出的文件**。早先只核验清单里列出的文件，
     * 于是把 manifest.json 里的某个条目删掉就能让 {@code verify} 报「通过」——
     * 实测：批次目录里 2 个产物，删掉 1 条清单后 verify 退出码 0、只字未提另一个文件还在。
     * 那违背了 docs/05 §6 的承诺「确认拿到的数据就是当初生成的那批、且未被篡改」。
     */
    public static Report verify(Path batchDir) {
        ManifestReader.Data data = ManifestReader.read(batchDir.resolve(MANIFEST));
        List<FileResult> results = new ArrayList<>();
        boolean ok = true;
        for (ManifestReader.Entry entry : data.entries()) {
            Path file = batchDir.resolve(entry.name());
            if (!Files.exists(file)) {
                results.add(new FileResult(entry.name(), false, "文件缺失"));
                ok = false;
                continue;
            }
            String actual = Checksums.sha256(file);
            boolean match = actual.equalsIgnoreCase(entry.sha256());
            results.add(new FileResult(entry.name(), match, match
                    ? "校验和一致"
                    : "校验和不符：期望 " + entry.sha256() + "，实际 " + actual));
            ok &= match;
        }
        for (FileResult extra : unlistedFiles(batchDir, data.entries())) {
            results.add(extra);
            ok = false;
        }
        return new Report(ok, results);
    }

    /**
     * 磁盘上存在、但清单里没列的文件——可能是事后塞进来的，或被人从清单里抹掉。
     *
     * <p>**必须递归**：产出本来就可能落在子目录（命名含 {@code {值:字段}} 的每行一图、
     * output path 自带子目录，见 {@code Manifest} 的注释），清单里记的也是「相对批次目录」
     * 的路径。早先只 {@code Files.list} 一层并过滤掉目录，于是往子目录里塞一份
     * **逐字节相同**的文件完全不被发现——实测 {@code verify} 照样报「核验通过」退出码 0。
     * 那正是这一段承诺要抓的篡改（「从清单里抹掉一个文件」），只是从顶层挪进了子目录。
     *
     * <p>有意不看子目录里的 {@code manifest.json}：批次里只会有一份清单（在根上），
     * 子目录里的同名文件同样是「多出的文件」，该报。
     */
    private static List<FileResult> unlistedFiles(Path batchDir, List<ManifestReader.Entry> entries) {
        Path base = batchDir.toAbsolutePath().normalize();
        Set<String> listed = new HashSet<>();
        for (ManifestReader.Entry entry : entries) {
            // 清单条目是「相对批次目录、用 / 分隔」的路径；统一成绝对路径再比对，
            // 否则同一文件的两副面孔（qrcode/row_1.png vs qrcode\row_1.png）会对不上。
            listed.add(base.resolve(entry.name().replace('/', java.io.File.separatorChar))
                    .normalize().toString());
        }
        List<FileResult> extras = new ArrayList<>();
        // Files.walk 默认**不跟随**符号链接目录：若跟随，一个指向批次之外的链接
        // 会让核验去扫无关目录；一个成环的链接会让 walk 自身卡死。
        try (var files = Files.walk(batchDir)) {
            files.filter(Files::isRegularFile)
                    .filter(f -> !isBatchManifest(base, f))
                    .filter(f -> !listed.contains(f.toAbsolutePath().normalize().toString()))
                    // 按**报出去的名字**排序，不按文件名：否则 a/z.txt 会插到 z/a.txt 旁边
                    .sorted(comparing(f -> relativeTo(base, f)))
                    .forEach(f -> {
                        String name = relativeTo(base, f);
                        extras.add(new FileResult(name, false,
                                "清单中无此文件（磁盘上多出，无法确认其来源）"));
                    });
        } catch (IOException e) {
            throw new UncheckedIOException("无法列出批次目录：" + batchDir, e);
        }
        return extras;
    }

    /**
     * 是不是**根上那份** manifest.json。
     *
     * <p>刻意比绝对路径而非文件名：子目录里的同名文件同样是「多出的文件」，该报——
     * 早先按文件名排除，等于给了「往子目录塞个 manifest.json」一个隐身位。
     */
    private static boolean isBatchManifest(Path base, Path f) {
        return f.getFileName().toString().equals(MANIFEST)
                && f.toAbsolutePath().normalize().equals(base.resolve(MANIFEST));
    }

    /** 报「相对批次目录、用 / 分隔」的名字，与清单条目同一形式，使用者才能直接对上。 */
    private static String relativeTo(Path base, Path f) {
        return base.relativize(f.toAbsolutePath().normalize()).toString().replace('\\', '/');
    }
}

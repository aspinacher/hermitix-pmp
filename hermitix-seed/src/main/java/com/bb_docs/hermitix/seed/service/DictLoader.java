package com.bb_docs.hermitix.seed.service;

import com.bb_docs.hermitix.seed.kernel.DictRegistry;
import com.bb_docs.hermitix.seed.spi.model.DictDef;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * 把脚本声明的字典装载成 {@link DictRegistry}（见 docs/09 §2）。
 *
 * <p>值集合在装载时快照并保持顺序稳定，因此按行号取值确定、可复现。
 */
public final class DictLoader {

    private DictLoader() {
    }

    /** 用当前目录作为基准装载（供无工作区概念的调用方使用）。 */
    public static DictRegistry load(List<DictDef> defs) {
        return load(defs, Path.of("."));
    }

    /** 字典文件按 UTF-8 读取（兼容旧调用方）。 */
    public static DictRegistry load(List<DictDef> defs, Path workspace) {
        return load(defs, workspace, StandardCharsets.UTF_8);
    }

    /**
     * 装载字典；**相对路径基于 {@code workspace} 解析**，**文件按 {@code charset} 读取**。
     *
     * <p>相对路径不以进程当前目录为基准：早先直接用 {@code Path.of(def.path())}，
     * 同一条命令换个目录启动就「无法读取字典文件」——而 {@code -w} 明明传了工作区。
     * 字典路径和脚本路径一样是「工作区内的资源」，必须基于 {@code workspace} 解析。
     *
     * <p>编码同样必须由调用方给：字典文件也同属一套
     * {@link com.bb_docs.hermitix.seed.service.WorkspaceConfig#defaultEncoding()} 约定。
     * 早先硬编码 UTF-8，配了 {@code encoding: GBK} 的工作区读 GBK 字典直接抛
     * {@code MalformedInputException}，而报错只说「无法读取字典文件」——
     * 既不说编码不符、也不说该用什么，用户无从下手（实测复现）。
     */
    public static DictRegistry load(List<DictDef> defs, Path workspace, Charset charset) {
        DictRegistry registry = new DictRegistry();
        for (DictDef def : defs) {
            registry.register(def.name(), valuesOf(def, workspace, charset));
        }
        return registry;
    }

    private static List<String> valuesOf(DictDef def, Path workspace, Charset charset) {
        return switch (def.source() == null ? "inline" : def.source()) {
            case "file" -> readFile(def, workspace, charset);
            case "inline" -> def.values();
            default -> throw new IllegalArgumentException(
                    "不支持的字典来源：" + def.source() + "（字典 " + def.name() + "）");
        };
    }

    /** 读文件字典：每行取第一个字段（逗号前），跳过空行。 */
    private static List<String> readFile(DictDef def, Path workspace, Charset charset) {
        if (def.path() == null) {
            throw new IllegalArgumentException("字典 " + def.name() + " 缺少 path");
        }
        Path file = Path.of(def.path());
        if (!file.isAbsolute()) {
            file = workspace.toAbsolutePath().resolve(file).normalize();
        }
        List<String> values = new ArrayList<>();
        try {
            for (String line : Files.readAllLines(file, charset)) {
                String trimmed = line.strip();
                if (trimmed.isEmpty()) {
                    continue;
                }
                int comma = trimmed.indexOf(',');
                values.add(comma >= 0 ? trimmed.substring(0, comma).strip() : trimmed);
            }
        } catch (IOException e) {
            throw new UncheckedIOException("无法读取字典文件：" + def.path()
                    + "（基于工作区 " + workspace + " 解析，按 " + charset + " 解码）", e);
        }
        return values;
    }
}

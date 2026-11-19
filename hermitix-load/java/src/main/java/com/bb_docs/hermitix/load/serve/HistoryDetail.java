package com.bb_docs.hermitix.load.serve;

import com.bb_docs.hermitix.load.json.Json;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

/**
 * 历史运行的详情读取（回看某次迭代的完整报告）。
 *
 * <p><b>安全</b>：只允许读工作目录内的文件——路径越界一律拒绝
 * （桌面传的路径来自历史列表，但桌面本身也是不可信输入；这与
 * {@code /api/scenario/raw} 的越界检查同一条纪律）。
 */
public final class HistoryDetail {

    private HistoryDetail() {
    }

    /**
     * 读一个历史终局快照。
     *
     * @param workDir 工作目录(边界)
     * @param rel     相对路径(或绝对路径——必须在 workDir 内)
     * @return summary JSON 的原文
     */
    public static String read(Path workDir, String rel) throws IOException {
        if (rel == null || rel.isBlank()) {
            throw new IllegalArgumentException("缺少 path");
        }
        Path base = workDir.toAbsolutePath().normalize();
        Path p = Path.of(rel);
        Path target = (p.isAbsolute() ? p : base.resolve(p)).normalize();
        if (!target.startsWith(base)) {
            throw new IllegalArgumentException("路径越出工作目录");
        }
        if (!Files.isRegularFile(target)) {
            throw new IOException("产物不存在: " + rel);
        }
        String txt = Files.readString(target, StandardCharsets.UTF_8);
        // 校验是 summary 形状(避免把任意 json 当报告返回)
        var v = Json.parseObject(txt);
        if (Json.objField(v, "total") == null) {
            throw new IOException("不是终局快照: " + rel);
        }
        return txt;
    }
}

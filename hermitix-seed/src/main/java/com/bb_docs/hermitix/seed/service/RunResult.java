package com.bb_docs.hermitix.seed.service;

import java.nio.file.Path;
import java.util.List;

/** 一次运行的结果：批次目录、运行标识、产出文件、清单路径。 */
public record RunResult(Path batchDir, String runId, List<Path> files, Path manifest) {

    public RunResult {
        files = List.copyOf(files);
    }
}

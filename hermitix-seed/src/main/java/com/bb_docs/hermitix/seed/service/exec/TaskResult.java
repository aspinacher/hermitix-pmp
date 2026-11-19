package com.bb_docs.hermitix.seed.service.exec;

import java.util.List;

/**
 * 任务执行结果（见 docs/30）。
 *
 * <p>**刻意不回传数据**：跨节点传回 GB 级产物既慢又会让「产物在哪」变成糊涂账。
 * 控制节点只认哈希与计数——它自己按 {@link Task#target()} 重算 sha256 做比对，
 * 因此这里的 {@link #sha256()} 是执行节点的「自报值」，用于尽早发现不一致。
 *
 * @param artifact 产物路径；**null 表示本任务不落盘**（如 jdbc 输出端）。
 *                控制节点据此决定是否入清单（见 docs/05 §6）
 * @param rows     实际写出的行数
 * @param sha256   产物的 SHA-256（小写十六进制）
 * @param problems 执行中遇到的问题；**非空即视为该任务失败**，与 {@code verify} 的语义一致
 */
public record TaskResult(String artifact, long rows, String sha256, List<String> problems) {

    public TaskResult {
        problems = problems == null ? List.of() : List.copyOf(problems);
    }

    /** 有落盘产物的成功结果。 */
    public static TaskResult ok(String artifact, long rows, String sha256) {
        return new TaskResult(artifact, rows, sha256, List.of());
    }

    /** 无落盘产物的成功结果（如 jdbc 输出端）。 */
    public static TaskResult okNoArtifact(long rows) {
        return new TaskResult(null, rows, null, List.of());
    }

    /** 失败结果：带原因，不参与清单登记。 */
    public static TaskResult failed(String artifact, String reason) {
        return new TaskResult(artifact, 0, null, List.of(reason));
    }

    public boolean ok() {
        return problems.isEmpty();
    }
}

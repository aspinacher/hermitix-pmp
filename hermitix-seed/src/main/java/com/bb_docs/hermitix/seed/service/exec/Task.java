package com.bb_docs.hermitix.seed.service.exec;

import com.bb_docs.hermitix.seed.spi.model.EntityDef;
import com.bb_docs.hermitix.seed.spi.model.OutputDef;
import com.bb_docs.hermitix.seed.spi.model.ScriptDef;

import java.nio.file.Path;
import java.util.Map;

/**
 * 一次执行单元（见 docs/30）：控制节点算好一切，执行节点只负责「照做」。
 *
 * <p>**为什么长这样**：任务边界就是「一个输出文件 + 它覆盖的那段行号」。
 * 分卷（{@code split: [maxRows: N]}）时一卷一个文件，「每行一文件」时一行一个文件，
 * 两者都落在这个格子里，因此不必为它们单开一套派发逻辑。
 *
 * <p>字段全部可 JSON 化（{@link Path} 以字符串传递）——这是 Phase 2 用 HTTP 传到
 * 另一台机器的前提。回传只用 {@link TaskResult} 的哈希与计数，**不回传数据本身**。
 *
 * @param script   完整脚本文声明（执行节点据此取实体定义与引用关系）
 * @param entity   本任务要生成的实体名
 * @param rowStart 行号区间起点（含）
 * @param rowEnd   行号区间终点（不含）
 * @param seed     种子（与串行完全一致，分片/分节点都不改它）
 * @param params   外部参数
 * @param output   本任务的输出端声明
 * @param target   产物的**绝对路径**，由控制节点算定；执行节点只往里写
 * @param shards   本任务内部的线程级分片数（{@code <=1} 为串行）；与跨节点派发正交
 * @param dictBase 字典文件等相对路径的解析基准（**必须是绝对路径**）
 * @param dictEncoding 字典文件的解码字符集名（如 {@code GBK}）；null 表示 UTF-8。
 *                     与 {@code dictBase} 同理：执行节点上的 {@code hermitix-seed.yaml}
 *                     与控制节点未必是同一份，不能让它自己猜
 * @param nodeId   派给了哪个节点（记账用）；本地执行为 null
 */
public record Task(ScriptDef script, String entity, long rowStart, long rowEnd, long seed,
                   Map<String, String> params, OutputDef output, Path target, int shards,
                   Path dictBase, String dictEncoding, String nodeId) {

    public Task {
        params = params == null ? Map.of() : Map.copyOf(params);
    }

    /** 不含分片数的便捷构造（等价于串行）。 */
    public Task(ScriptDef script, String entity, long rowStart, long rowEnd, long seed,
                Map<String, String> params, OutputDef output, Path target) {
        this(script, entity, rowStart, rowEnd, seed, params, output, target, 1, null, null, null);
    }

    /** 不带队内编码的构造（等价于 UTF-8）。 */
    public Task(ScriptDef script, String entity, long rowStart, long rowEnd, long seed,
                Map<String, String> params, OutputDef output, Path target, int shards,
                Path dictBase) {
        this(script, entity, rowStart, rowEnd, seed, params, output, target, shards,
                dictBase, null, null);
    }

    /** 换一个节点标识，其余不变（派分时用来记账）。 */
    public Task withNodeId(String nodeId) {
        return new Task(script, entity, rowStart, rowEnd, seed, params, output, target, shards,
                dictBase, dictEncoding, nodeId);
    }

    /** 本任务覆盖的行数。 */
    public long rowCount() {
        return Math.max(0, rowEnd - rowStart);
    }

    /** 在 {@code script} 中按名字取实体定义；找不到即编程错误，直接失败。 */
    public EntityDef entityDef() {
        return script.entities().stream()
                .filter(e -> e.name().equals(entity))
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException("脚本中不存在实体：" + entity));
    }
}

package com.bb_docs.hermitix.load.store;

import java.time.Instant;

/**
 * 一轮压测的运行史（{@code run_records} 行的只读值对象，规范 §3 record）。
 *
 * <p>文件产物（out/ 下的终局汇总与报表）仍是权威明细；这张表是
 * 运行史的数据库索引——serve/管控台按它回答"最近跑了什么、结果如何"。
 *
 * @param id         自增主键（insert 后由 XML keyProperty 回填进载体）
 * @param scenario   场景名（scenario.name，非文件路径）
 * @param startedAt 启动时刻（引擎侧由"结束时刻-耗时"推得；TIMESTAMP 列
 *                   用 Instant 承载——MyBatis 内置 InstantTypeHandler 双库通用）
 * @param elapsedSec 耗时（秒）
 * @param iterations 迭代数
 * @param tps        平均 TPS
 * @param errorRate  错误率（0..1）
 * @param exitCode   进程退出码口径的判定（0=SLA 达成/未配 SLA，2=SLA 未达成）
 */
public record RunRecord(Long id, String scenario, Instant startedAt, double elapsedSec,
                        long iterations, double tps, double errorRate, int exitCode) {
}

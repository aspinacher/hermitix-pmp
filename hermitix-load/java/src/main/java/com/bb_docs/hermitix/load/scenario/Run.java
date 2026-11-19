package com.bb_docs.hermitix.load.scenario;

/** 结束方式——与 Go 版 {@code internal/scenario.Run} 逐字段对应。 */
public final class Run {

    /** duration | iterations | manual。 */
    public String mode;
    public int durationSec;
    public int iterations;
}

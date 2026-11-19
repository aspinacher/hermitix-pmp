package com.bb_docs.hermitix.load.scenario;

/** 流控声明——与 Go 版 {@code internal/scenario.Throttle} 逐字段对应。 */
public final class Throttle {

    /** open | fixed | closed。 */
    public String mode;
    /** fixed 模式的目标 TPS。 */
    public int tps;
}

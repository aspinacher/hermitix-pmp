package com.bb_docs.hermitix.load.scenario;

/** 启动曲线——与 Go 版 {@code internal/scenario.Rampup} 逐字段对应。 */
public final class Rampup {

    /** all | rampup | step。 */
    public String mode;
    /** rampup 模式：线性爬升秒数。 */
    public int rampupSec;
    public Step step = new Step();

    /** step 模式：每 everySec 秒加 addUsers 个用户。 */
    public static final class Step {
        public int everySec;
        public int addUsers;
    }
}

package com.bb_docs.hermitix.load.scenario;

/** 脚本声明——与 Go 版 {@code internal/scenario.Script} 逐字段对应。 */
public final class Script {

    /** lua | go | yaml。 */
    public String type;
    /** lua / yaml 模式：文件路径。 */
    public String path;
    /** go 模式：脚本注册名。 */
    public String name;
    public Protocol protocol = new Protocol();

    /**
     * 协议声明——与 Go 版 {@code internal/scenario.Protocol} 逐字段对应。
     *
     * <p><b>Options 是驱动自定义参数的透传</b>（endpoint、端口、超时…）：
     * 不逐个建模到 scenario——每加一个协议选项就改公共结构，会让所有
     * 既有配置都要重新校验。透传让驱动自己解释（Go 侧同一条注释）。
     * 阶段 5 的插件接线就是读它拿 endpoint。
     */
    public static final class Protocol {
        public String driver;
        public String mode;
        /** 驱动自定义参数，原样传给驱动的 SessionConfig.Options。 */
        public java.util.Map<String, String> options = new java.util.LinkedHashMap<>();
    }
}

package com.bb_docs.hermitix.orbit.perf;

/**
 * 结果输出口令的外置引用（TD-4）：库里存 `env:名字`，**明文不进库**；下发执行机时才从进程环境解析。
 *
 * <p>动机——口令（DB / InfluxDB / Kafka 的密码或 Token）此前随场景配置**明文落库**（仅回显脱敏，
 * 存储仍是明文）。改为**环境变量引用**后：库中只有 `env:PERF_SINK_SECRET` 这样的指针，
 * 真正的密钥只存在于部署环境（容器 env / K8s Secret），入库的凭证拷贝不再泄露。</p>
 */
final class SinkSecret {

    private static final String PREFIX = "env:";

    private SinkSecret() {
    }

    /** 把环境变量名包成库中存的引用值。 */
    static String ref(String envName) {
        return PREFIX + envName.trim();
    }

    /** 该库值是否为环境变量引用。 */
    static boolean isRef(String stored) {
        return stored != null && stored.startsWith(PREFIX);
    }

    /** 引用的环境变量名（非引用返回 null）。 */
    static String envName(String stored) {
        return isRef(stored) ? stored.substring(PREFIX.length()).trim() : null;
    }

    /**
     * 解析成真正要下发的口令：引用则读进程环境（变量缺失回落空串），否则原样返回。
     * **只有下发路径调用它**——读取回显路径绝不调用，以免把明文回给前端。
     */
    static String resolve(String stored) {
        if (!isRef(stored)) {
            return stored == null ? "" : stored;
        }
        String value = System.getenv(envName(stored));
        return value == null ? "" : value;
    }
}

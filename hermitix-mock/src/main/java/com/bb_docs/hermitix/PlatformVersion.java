package com.bb_docs.hermitix;

/**
 * 平台版本号（代码内的单一事实源）。
 *
 * <p><b>为什么不用 Maven 资源过滤注入版本</b>：本项目的 yaml 大量使用
 * {@code ${HERMITIX_XXX:默认}} 占位符，一旦开启 resource filtering，
 * Maven 会把这些占位符当成自己的属性去解析，把配置改坏。故版本号在三处各存一份：
 * <ul>
 *   <li>{@code pom.xml} 的 {@code <version>}——决定产物名（{@code hermitix-mock-<版本>.jar}）</li>
 *   <li>{@code application.yaml} 的 {@code hermitix.common.version}——对外展示</li>
 *   <li>本常量的 {@link #VALUE}——代码内引用（启动日志、下发计划里的 jar 路径）</li>
 * </ul>
 * 三者的**一致性由 {@code VersionConsistencyTest} 钉住**：改版本必须同时改这三处，
 * 漏掉任何一处测试即失败（此前版本号曾在 8 个文件里各写一遍，改一次极易漏）。
 */
public final class PlatformVersion {

    /** 版本号。 */
    public static final String VALUE = "1.1.2";

    /** 发布产物名（下发计划按此路径上传 fat jar）。 */
    public static final String JAR_NAME = "hermitix-" + VALUE + ".jar";

    private PlatformVersion() {
    }
}

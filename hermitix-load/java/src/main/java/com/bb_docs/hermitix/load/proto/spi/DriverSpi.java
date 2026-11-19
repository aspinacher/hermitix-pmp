package com.bb_docs.hermitix.load.proto.spi;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * jar 协议插件的 SPI（2026-11-17 拍板：全协议 jar 化，方案见 docs/协议插件/插件方案.md）。
 *
 * <p><b>契约与 C ABI 逐字同形</b>（与 PluginDriver 的六个导出函数一一对应），
 * 因此每个 C 插件重写成 jar 插件是机械平移，测试期望原样沿用：
 * <ul>
 *   <li>配置键：endpoint / headers / timeoutMs / options / deps（小写，与 Go cfgFrom 一致）；</li>
 *   <li>请求信封：{"step":...,"req":...}——req 是脚本传的对象；</li>
 *   <li>响应 JSON：{step, statusCode, body, err, errKind}（与 Go proto.Result 一致）；
 *       <b>空响应 = 会话断</b>，上层 PluginSession 据此重连一次；</li>
 *   <li>errKind 沿用引擎六分类口径，插件不得自造类别、不得静默吞错误。</li>
 * </ul>
 *
 * <p><b>可见性</b>：插件 jar 内的类只能看到本包、com.bb_docs.hermitix.load.json
 * （及其依赖 BucketJsonEscape）与 JDK——引擎其余内部类被加载器直接拒绝，
 * 既挡住对引擎实现的误依赖，也堵住"委托失败后从插件 jar 偷带同名引擎类"的口子。
 *
 * <p><b>会话隔离</b>：open 返回的会话对象归插件私有；引擎保证同一会话不被两个
 * 虚拟用户并发使用（每用户一个会话，与 PluginSession 的既有纪律一致）。
 */
public interface DriverSpi {

    /** SPI 版本：与引擎侧校验值对不上就拒绝加载并记账。 */
    int ABI_VERSION = 1;

    /** 插件 ABI 版本（必须等于 {@link #ABI_VERSION}）。 */
    int abiVersion();

    /** 驱动名（注册键，如 "websocket"；与场景 script.protocol.driver 对应）。 */
    String name();

    /** 建立会话；返回插件私有的会话对象（不可为 null）。 */
    Object open(SpiConfig cfg) throws Exception;

    /** 执行一次交互；返回响应 JSON 文本（形状见类注释）。 */
    String doOnce(Object session, String step, Object req) throws Exception;

    /** 关闭会话；必须幂等。 */
    void close(Object session) throws Exception;

    /**
     * 会话配置（与 PluginDriver.SessionConfig 同形，独立定义——
     * 插件侧不依赖引擎内部类即可编译）。
     */
    final class SpiConfig {
        public String endpoint;
        public Map<String, String> headers = new LinkedHashMap<>();
        public int timeoutMs;
        public Map<String, String> options = new LinkedHashMap<>();
        public Map<String, Object> deps = new LinkedHashMap<>();
    }
}

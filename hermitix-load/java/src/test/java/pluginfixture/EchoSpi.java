package pluginfixture;

import com.bb_docs.hermitix.load.proto.spi.DriverSpi;

import java.util.HashMap;
import java.util.Map;

/**
 * jar 插件契约测试的样例实现：回声驱动。
 *
 * <p>响应把 step 与配置里的 endpoint 原样拼回，便于断言
 * "配置经 SessionConfig → SpiConfig 真的传到了插件"。
 * 会话对象就是一个小 Map（endpoint + closed 标记），不引自定义类型，
 * jar 里除本类外不需要别的类文件。
 */
public final class EchoSpi implements DriverSpi {

    @Override
    public int abiVersion() {
        return ABI_VERSION;
    }

    @Override
    public String name() {
        return "echo-test";
    }

    @Override
    public Object open(SpiConfig cfg) {
        Map<String, Object> s = new HashMap<>();
        s.put("endpoint", cfg.endpoint == null ? "" : cfg.endpoint);
        s.put("closed", Boolean.FALSE);
        return s;
    }

    @Override
    @SuppressWarnings("unchecked")
    public String doOnce(Object session, String step, Object req) {
        Map<String, Object> s = (Map<String, Object>) session;
        return "{\"step\":\"" + step + "\",\"statusCode\":200,\"body\":\"ep="
                + s.get("endpoint") + "\"}";
    }

    @Override
    public void close(Object session) {
        ((Map<String, Object>) session).put("closed", Boolean.TRUE);
    }
}

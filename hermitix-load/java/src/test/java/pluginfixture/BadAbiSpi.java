package pluginfixture;

import com.bb_docs.hermitix.load.proto.spi.DriverSpi;

/** ABI 版本不对的坏插件：加载必须被拒绝并进注册表的 skipped 记账。 */
public final class BadAbiSpi implements DriverSpi {

    @Override
    public int abiVersion() {
        return 99;
    }

    @Override
    public String name() {
        return "bad-abi";
    }

    @Override
    public Object open(SpiConfig cfg) {
        return new Object();
    }

    @Override
    public String doOnce(Object session, String step, Object req) {
        return "{}";
    }

    @Override
    public void close(Object session) {
    }
}

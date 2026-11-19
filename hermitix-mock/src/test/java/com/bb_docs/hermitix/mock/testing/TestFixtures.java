package com.bb_docs.hermitix.mock.server.testing;

import java.io.IOException;
import java.io.InputStream;
import java.net.ServerSocket;

import static org.junit.jupiter.api.Assertions.assertNotNull;

/**
 * 测试侧最通用的几件小工具（与协议无关、与 zip 无关）。
 *
 * <p>为什么抽出来：这些一两句话的方法曾在多个测试类里各写一份——
 * {@link #freePort()} 出现在 5 个类、{@link #readClassBytes(Class)} 出现在 4 个类。
 * 单个看都是琐碎重复，合起来却是同一模式的第二波（第一波是
 * {@link ZipFixtures} 收敛 18 处 zipGroup）。
 *
 * <p>分工：与 zip 构造相关的放 {@link ZipFixtures}，与 Netty codec 相关的放
 * {@code TcpCodecFixtures}，**只有真正通用的才进本类**——不搞一个大而全的 Fixtures。
 */
public final class TestFixtures {

    private TestFixtures() {
    }

    /**
     * 取一个空闲 TCP 端口（让 OS 分配，避开写死端口互相争抢）。
     *
     * <p>典型用法：起服务前先拿端口，再把端口交给被测组件。
     * ⚠ 有小竞态：拿到端口到真正 bind 之间别人可能抢走——集成测试场景下可接受，
     * 真要稳可用 {@code new ServerSocket(port)} 持有到服务起好。
     */
    public static int freePort() {
        try (ServerSocket s = new ServerSocket(0)) {
            return s.getLocalPort();
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    /**
     * 读一个类自己的 {@code .class} 字节（供扩展层扫描/描述用）。
     *
     * <p>用 classloader 的资源路径取，依赖该类在测试 classpath 上；
     * 取不到直接断言失败（那是测试配置错了，不是可恢复情况）。
     */
    public static byte[] readClassBytes(Class<?> type) throws IOException {
        String res = type.getName().replace('.', '/') + ".class";
        try (InputStream in = type.getClassLoader().getResourceAsStream(res)) {
            assertNotNull(in, "classpath 上找不到 " + res);
            return in.readAllBytes();
        }
    }
}

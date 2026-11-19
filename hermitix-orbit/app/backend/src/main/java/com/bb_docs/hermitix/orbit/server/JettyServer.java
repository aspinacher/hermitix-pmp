package com.bb_docs.hermitix.orbit.server;

import com.bb_docs.hermitix.orbit.web.HttpResponseSink;
import com.bb_docs.hermitix.orbit.web.RawHttp;
import com.bb_docs.hermitix.orbit.web.RequestHandler;
import org.eclipse.jetty.http.HttpField;
import org.eclipse.jetty.io.Content;
import org.eclipse.jetty.server.Handler;
import org.eclipse.jetty.server.Request;
import org.eclipse.jetty.server.Response;
import org.eclipse.jetty.server.Server;
import org.eclipse.jetty.server.ServerConnector;
import org.eclipse.jetty.server.handler.gzip.GzipHandler;
import org.eclipse.jetty.util.BufferUtil;
import org.eclipse.jetty.util.Callback;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.net.SocketAddress;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.function.Consumer;

/**
 * Jetty 引擎（**回滚位**）：把既有 Jetty 12 装配收拢进来，适配到引擎无关的
 * {@link RawHttp} / {@link HttpResponseSink} 面。
 *
 * <p><b>为什么保留</b>：{@code SERVER_ENGINE=jetty} 即整体回滚——迁移风险的对冲
 * （41 册 §2.3 步骤 2）；稳态运行若干版本后按方案再退役。业务管线在两侧完全同源，
 * 本类只做 I/O 形状转换（Request → RawHttp、Response+Callback → Sink）。</p>
 *
 * <p>压缩沿用 Jetty 自带 {@link GzipHandler}（文本类、≥1024 字节、Accept-Encoding 协商）。</p>
 *
 * @author aspinacher
 * @since 2026-11-18
 */
public final class JettyServer {

    private static final Logger log = LoggerFactory.getLogger(JettyServer.class);

    private JettyServer() {
    }

    /** 起 Jetty 引擎，返回已启动（端口已绑定）的服务句柄。 */
    public static OrbitServer start(int port, RequestHandler requestHandler) throws Exception {
        Server server = new Server(port);
        GzipHandler gzip = new GzipHandler();
        gzip.setMinGzipSize(1024);   // 太小的不压（头开销反而更大）
        gzip.addIncludedMimeTypes(
                "text/html", "text/css", "text/plain",
                "text/javascript", "application/javascript",
                "application/json", "image/svg+xml");
        gzip.setHandler(new HandlerAdapter(requestHandler));
        server.setHandler(gzip);
        server.start();
        int bound = ((ServerConnector) server.getConnectors()[0]).getLocalPort();
        log.info("Jetty 引擎已启动：http://localhost:{}（SERVER_ENGINE=jetty 回滚位）", bound);
        return new JettyOrbitServer(server, bound);
    }

    /** OrbitServer 的 Jetty 包装：stop() 即 Jetty stop()（Jetty 自身等待在途请求完成）。 */
    private record JettyOrbitServer(Server server, int port) implements OrbitServer {

        @Override
        public void stop() throws Exception {
            server.stop();
            log.info("Jetty 引擎已停止，端口 {} 已释放", port);
        }
    }

    /** Jetty Handler → 业务管线的适配：读入面 + 写出面 + traceId 生命周期都在这里搭桥。 */
    private static final class HandlerAdapter extends Handler.Abstract {

        private final RequestHandler requestHandler;

        private HandlerAdapter(RequestHandler requestHandler) {
            this.requestHandler = requestHandler;
        }

        @Override
        public boolean handle(Request request, Response response, Callback callback) {
            requestHandler.serve(new JettyRawHttp(request),
                    new JettyResponseSink(response, callback));
            return true;
        }
    }

    /** Jetty {@code Request} 的读入面实现。 */
    private record JettyRawHttp(Request request) implements RawHttp {

        @Override
        public String method() {
            return request.getMethod();
        }

        @Override
        public String path() {
            return request.getHttpURI().getPath();
        }

        @Override
        public String query() {
            return request.getHttpURI().getQuery();
        }

        @Override
        public Map<String, String> headers() {
            Map<String, String> headers = new LinkedHashMap<>();
            for (HttpField field : request.getHeaders()) {
                headers.put(field.getName().toLowerCase(Locale.ROOT), field.getValue());
            }
            return headers;
        }

        @Override
        public String remoteAddress() {
            try {
                SocketAddress address = request.getConnectionMetaData().getRemoteSocketAddress();
                return address == null ? null : address.toString();
            } catch (Exception ignored) {
                return null;
            }
        }

        @Override
        public byte[] body() {
            try {
                return Content.Source.asInputStream(request).readAllBytes();
            } catch (Exception ex) {
                throw new IllegalStateException("读取请求体失败", ex);
            }
        }
    }

    /** Jetty {@code Response + Callback} 的写出面实现。 */
    private static final class JettyResponseSink implements HttpResponseSink {

        private final Response response;
        private final Callback completion;

        private JettyResponseSink(Response response, Callback completion) {
            this.response = response;
            this.completion = completion;
        }

        @Override
        public void setStatus(int status) {
            response.setStatus(status);
        }

        @Override
        public void putHeader(String name, String value) {
            response.getHeaders().put(name, value);
        }

        @Override
        public void write(boolean last, ByteBuffer buffer, Runnable onSuccess, Consumer<Throwable> onFailure) {
            if (last) {
                // 一次性响应:写完即完结请求——必须把**框架 callback** 交给 Jetty(写完成 = 请求完结),
                // 否则请求永不完结、keep-alive 通道挂死(实测:首请求之后客户端等响应结束全部卡住)
                response.write(true, buffer, completion);
            } else {
                // 流式帧(SSE):写完不能完结请求,回调只驱动泵;失败触发连接清理
                response.write(false, buffer, Callback.from(
                        onSuccess == null ? () -> { } : onSuccess,
                        onFailure == null ? error -> { } : onFailure));
            }
        }

        /** 流式响应完结：Jetty 侧即「请求处理成功」，由容器补分块终结符。 */
        @Override
        public void finish() {
            completion.succeeded();
        }

        @Override
        public void fail(Throwable error) {
            completion.failed(error);
        }
    }
}

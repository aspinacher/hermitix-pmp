package com.bb_docs.hermitix.orbit.web;

import com.bb_docs.hermitix.orbit.common.ApiException;
import org.eclipse.jetty.http.HttpFields;
import org.eclipse.jetty.http.MultiPart;
import org.eclipse.jetty.io.Content;
import org.eclipse.jetty.util.BufferUtil;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/**
 * `multipart/form-data` 的解析（目前用于插件包上传）。
 *
 * <p><b>为什么用 Jetty 自带的解析器</b>：多部分的分隔边界可能与**二进制内容**恰好撞上，
 * 手写边界扫描极易在那种情况下切错，而且二进制一旦被当成字符串处理就会损坏。
 * 这类解析不值得自己发明——用服务器自带的实现。</p>
 *
 * @author aspinacher
 * @since 2026-10-04
 */
public final class MultiPartForm {

    private MultiPartForm() {
    }

    /** 上传的文件。 */
    public static class UploadedFile {
        public String fieldName;
        public String fileName;
        public byte[] content;

        public UploadedFile(String fieldName, String fileName, byte[] content) {
            this.fieldName = fieldName;
            this.fileName = fileName;
            this.content = content;
        }
    }

    /** 解析结果：文本字段 + 文件。 */
    public static class Form {
        public Map<String, String> fields = new HashMap<>();
        public Map<String, UploadedFile> files = new HashMap<>();
    }

    /** Content-Type 是否是多部分表单。 */
    public static boolean isMultipart(String contentType) {
        return contentType != null
                && contentType.toLowerCase(Locale.ROOT).startsWith("multipart/form-data");
    }

    /**
     * 解析请求体。
     *
     * @param contentType 请求头 `Content-Type`（含 boundary）
     * @param body 原始请求体字节
     * @return 文本字段与文件
     */
    public static Form parse(String contentType, byte[] body) {
        String boundary = MultiPart.extractBoundary(contentType);
        if (boundary == null) {
            throw ApiException.invalid("不是合法的 multipart 请求（缺少 boundary）");
        }
        Form form = new Form();
        MultiPart.Parser parser = new MultiPart.Parser(boundary, new Listener(form));
        parser.parse(Content.Chunk.from(ByteBuffer.wrap(body), true));
        return form;
    }

    /**
     * 收集每个部分的监听器。
     *
     * <p>注意覆写的是 `onPart`（基类在 `onPartEnd` 里调它）——那是「一个部分解析完成」的回调，
     * 此时字段名与文件名才齐。别去覆盖 `onPartEnd`，那会把基类的转发顶掉。</p>
     */
    private static final class Listener extends MultiPart.AbstractPartsListener {

        private final Form form;
        private ByteArrayOutputStream out = new ByteArrayOutputStream();

        private Listener(Form form) {
            this.form = form;
        }

        @Override
        public void onPartBegin() {
            out = new ByteArrayOutputStream();
        }

        @Override
        public void onPartContent(Content.Chunk chunk) {
            try {
                out.write(BufferUtil.toArray(chunk.getByteBuffer()));
            } catch (IOException ex) {
                // ByteArrayOutputStream 的 write 不会真的 IO 失败，包成运行时异常即可
                throw new UncheckedIOException(ex);
            }
        }

        @Override
        public void onPart(String name, String fileName, HttpFields headers) {
            byte[] bytes = out.toByteArray();
            if (fileName != null) {
                form.files.put(name, new UploadedFile(name, fileName, bytes));
            } else {
                form.fields.put(name, new String(bytes, StandardCharsets.UTF_8));
            }
        }
    }
}

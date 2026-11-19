package com.bb_docs.hermitix.orbit.web;

import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 服务端收到的请求（由 {@link RequestHandler} 从 HTTP 请求抽出，交给脚本）。
 *
 * <p>去 Spring 后没有 `@RequestParam`/`@RequestBody` 自动绑定——脚本按需取值：
 * `request.param('pageNum')` / `request.intParam('pageSize', 20)` / `request.pathVar('id')` /
 * `request.body()`（JSON → `Map`）/ `request.header('X-User-Name')`。</p>
 *
 * @author aspinacher
 * @since 2026-10-04
 */
public class ServerRequest {

    /** HTTP 方法（GET/POST/…） */
    public String method;
    /** 请求路径 */
    public String path;
    /** 路径变量（由路由模式 `/{id}` 解出） */
    public Map<String, String> pathVars = new HashMap<>();
    /** 查询参数 */
    public Map<String, String> params = new HashMap<>();
    /** 请求头（键统一小写） */
    public Map<String, String> headers = new HashMap<>();
    /** 客户端地址（取不到时为空；反向代理下真实来源见 `X-Forwarded-For`） */
    public String remoteAddress;
    /** JSON 请求体（解析为 Map；非 JSON、无体或**数组体**时为空 Map） */
    public Map<String, Object> body = new HashMap<>();
    /** JSON 请求体为**数组**时的形态（对象体见 {@link #body()}） */
    public List<Object> bodyList = List.of();
    /** multipart 表单的文本字段（非 multipart 请求为空） */
    public Map<String, String> fields = new HashMap<>();
    /** multipart 表单上传的文件：字段名 → 文件（非 multipart 请求为空） */
    public Map<String, MultiPartForm.UploadedFile> files = new HashMap<>();

    /** 查询参数，缺省用 fallback。 */
    public String param(String name) {
        return param(name, null);
    }

    /** 查询参数，缺省用 fallback。 */
    public String param(String name, String fallback) {
        String value = params.get(name);
        return value == null || value.isEmpty() ? fallback : value;
    }

    /** 整型查询参数，缺省用 fallback。 */
    public int intParam(String name, int fallback) {
        String value = param(name);
        return value == null ? fallback : Integer.parseInt(value.trim());
    }

    /** 路径变量。 */
    public String pathVar(String name) {
        return pathVars.get(name);
    }

    /** 请求头（大小写不敏感）。 */
    public String header(String name) {
        return name == null ? null : headers.get(name.toLowerCase(Locale.ROOT));
    }

    /** JSON 请求体（对象形态）。 */
    public Map<String, Object> body() {
        return body;
    }

    /** JSON 请求体（数组形态）；不是数组时返回空列表。 */
    public List<Object> bodyList() {
        return bodyList;
    }

    /** multipart 表单里名为 name 的文件；没有则返回 null。 */
    public MultiPartForm.UploadedFile file(String name) {
        return files.get(name);
    }

    /** multipart 表单里的文本字段。 */
    public String field(String name) {
        return field(name, null);
    }

    /** multipart 表单里的文本字段，缺省用 fallback。 */
    public String field(String name, String fallback) {
        String value = fields.get(name);
        return value == null || value.isEmpty() ? fallback : value;
    }
}

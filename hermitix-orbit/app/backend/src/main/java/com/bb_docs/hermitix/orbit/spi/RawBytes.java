package com.bb_docs.hermitix.orbit.spi;

/**
 * **字节原样响应**：与 {@link RawResponse} 同义，但正文是**二进制**——图片 / 任意格式附件**下载**用。
 *
 * <p>{@link RawResponse} 的正文是 {@code String}（按 UTF-8 写出），喂二进制会损坏；下载类接口
 * （编辑器插图与附件）改用本类型，内核按 {@code status + contentType + bytes} 原样写回、**不套信封**。</p>
 *
 * @author aspinacher
 * @since 2026-10-15
 */
public record RawBytes(int status, String contentType, byte[] body) {
}

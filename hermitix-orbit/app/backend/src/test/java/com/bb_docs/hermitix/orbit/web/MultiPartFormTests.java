package com.bb_docs.hermitix.orbit.web;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * `multipart/form-data` 解析：文本字段、文件、以及**文件内容里的二进制不被损坏**。
 *
 * @author aspinacher
 * @since 2026-10-04
 */
class MultiPartFormTests {

    private static final String BOUNDARY = "----HermitixTestBoundary";

    @Test
    void parsesTextFieldsAndFiles() throws Exception {
        byte[] binary = new byte[]{0x50, 0x4b, 0x03, 0x04, (byte) 0xff, (byte) 0xfe, 0x00, 0x41};
        byte[] body = multipart(
                new String[]{"name=\"signature\""}, "Lm6c8w==".getBytes(StandardCharsets.UTF_8),
                new String[]{"name=\"file\"; filename=\"demo.zip\""}, binary);

        MultiPartForm.Form form = MultiPartForm.parse(
                "multipart/form-data; boundary=" + BOUNDARY, body);

        assertEquals("Lm6c8w==", form.fields.get("signature"));
        assertNotNull(form.files.get("file"));
        assertEquals("demo.zip", form.files.get("file").fileName);
        assertArrayEquals(binary, form.files.get("file").content);
    }

    @Test
    void isMultipartDetectsContentType() {
        assertTrue(MultiPartForm.isMultipart("multipart/form-data; boundary=x"));
        assertTrue(MultiPartForm.isMultipart("Multipart/Form-Data; boundary=x"));
        assertFalse(MultiPartForm.isMultipart("application/json"));
        assertFalse(MultiPartForm.isMultipart(null));
    }

    @Test
    void missingBoundaryIsRejected() {
        RuntimeException error = assertThrows(RuntimeException.class,
                () -> MultiPartForm.parse("multipart/form-data", new byte[0]));
        assertTrue(error.getMessage().contains("boundary"));
    }

    /** 拼一个 multipart 请求体（两组：一个文本字段、一个文件）。 */
    private static byte[] multipart(String[] textDisposition, byte[] textContent,
                                    String[] fileDisposition, byte[] fileContent) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        writePart(out, textDisposition[0], textContent);
        writePart(out, fileDisposition[0], fileContent);
        out.write(("--" + BOUNDARY + "--\r\n").getBytes(StandardCharsets.UTF_8));
        return out.toByteArray();
    }

    private static void writePart(ByteArrayOutputStream out, String disposition, byte[] content) throws Exception {
        out.write(("--" + BOUNDARY + "\r\n").getBytes(StandardCharsets.UTF_8));
        out.write(("Content-Disposition: form-data; " + disposition + "\r\n").getBytes(StandardCharsets.UTF_8));
        out.write("\r\n".getBytes(StandardCharsets.UTF_8));
        out.write(content);
        out.write("\r\n".getBytes(StandardCharsets.UTF_8));
    }
}

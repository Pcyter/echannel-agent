package com.nxch.agent.core.attachment;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;

import java.nio.charset.StandardCharsets;
import java.util.Locale;

/**
 * 文档附件文本提取：TXT/MD 直读、PDF 用 PDFBox 提取。
 *
 * <p>提取文本上限默认 {@code 32768} 字符（{@code maxChars}），超出截断并标记；PDF 无文本层（扫描件）
 * 或解析失败时返回失败结果，由上层向用户给出可读提示，不抛出底层异常。</p>
 */
public class AttachmentTextExtractor {

    public static final int DEFAULT_MAX_CHARS = 32 * 1024;
    public static final String MESSAGE_EXTRACT_FAILED = "文档内容提取失败";

    /** 提取结果：{@code success=false} 时 {@code message} 为面向用户的失败文案。 */
    public record ExtractionResult(boolean success, String text, boolean truncated, String message) {

        public static ExtractionResult ok(String text, boolean truncated) {
            return new ExtractionResult(true, text == null ? "" : text, truncated, null);
        }

        public static ExtractionResult failure(String message) {
            return new ExtractionResult(false, "", false, message);
        }
    }

    private final int maxChars;

    public AttachmentTextExtractor() {
        this(DEFAULT_MAX_CHARS);
    }

    public AttachmentTextExtractor(int maxChars) {
        this.maxChars = maxChars > 0 ? maxChars : DEFAULT_MAX_CHARS;
    }

    /**
     * 按文件名/类型提取文本。
     *
     * @param fileName    原始文件名（用于判断 .pdf/.txt/.md）
     * @param contentType MIME 类型（可为空）
     * @param bytes       文档字节
     */
    public ExtractionResult extract(String fileName, String contentType, byte[] bytes) {
        if (bytes == null || bytes.length == 0) {
            return ExtractionResult.failure(MESSAGE_EXTRACT_FAILED);
        }
        String name = fileName == null ? "" : fileName.toLowerCase(Locale.ROOT);
        String type = contentType == null ? "" : contentType.toLowerCase(Locale.ROOT);
        try {
            if (name.endsWith(".pdf") || type.contains("pdf")) {
                return extractPdf(bytes);
            }
            if (name.endsWith(".txt") || name.endsWith(".md")
                    || type.startsWith("text/") || type.contains("markdown")) {
                return limit(new String(bytes, StandardCharsets.UTF_8));
            }
            return ExtractionResult.failure(MESSAGE_EXTRACT_FAILED);
        } catch (RuntimeException | java.io.IOException e) {
            return ExtractionResult.failure(MESSAGE_EXTRACT_FAILED);
        }
    }

    private ExtractionResult extractPdf(byte[] bytes) throws java.io.IOException {
        try (PDDocument document = Loader.loadPDF(bytes)) {
            String text = new PDFTextStripper().getText(document);
            if (text == null || text.isBlank()) {
                return ExtractionResult.failure(MESSAGE_EXTRACT_FAILED);
            }
            return limit(text);
        }
    }

    private ExtractionResult limit(String text) {
        String normalized = text == null ? "" : text;
        if (normalized.length() <= maxChars) {
            return ExtractionResult.ok(normalized, false);
        }
        return ExtractionResult.ok(normalized.substring(0, maxChars) + "（内容过长，已截断）", true);
    }
}

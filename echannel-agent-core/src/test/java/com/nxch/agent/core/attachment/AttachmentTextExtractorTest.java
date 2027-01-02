package com.nxch.agent.core.attachment;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;

class AttachmentTextExtractorTest {

    private final AttachmentTextExtractor extractor = new AttachmentTextExtractor();

    @Test
    void txtAndMarkdownReadDirectly() {
        byte[] bytes = "第一章 概要".getBytes(StandardCharsets.UTF_8);

        AttachmentTextExtractor.ExtractionResult txt =
                extractor.extract("notes.txt", "text/plain", bytes);
        AttachmentTextExtractor.ExtractionResult md =
                extractor.extract("spec.md", "text/markdown", bytes);

        assertThat(txt.success()).isTrue();
        assertThat(txt.text()).contains("第一章 概要");
        assertThat(md.success()).isTrue();
        assertThat(md.text()).contains("第一章 概要");
    }

    @Test
    void pdfTextLayerIsExtracted() throws IOException {
        byte[] pdf = pdfWithText("Section 3: retry policy");

        AttachmentTextExtractor.ExtractionResult result =
                extractor.extract("requirement.pdf", "application/pdf", pdf);

        assertThat(result.success()).isTrue();
        assertThat(result.text()).contains("Section 3: retry policy");
        assertThat(result.truncated()).isFalse();
    }

    @Test
    void scannedPdfWithoutTextLayerReturnsReadableFailure() throws IOException {
        byte[] emptyPdf = emptyPdf();

        AttachmentTextExtractor.ExtractionResult result =
                extractor.extract("scan.pdf", "application/pdf", emptyPdf);

        assertThat(result.success()).isFalse();
        assertThat(result.message()).isEqualTo(AttachmentTextExtractor.MESSAGE_EXTRACT_FAILED);
    }

    @Test
    void brokenPdfBytesDoNotThrow() {
        AttachmentTextExtractor.ExtractionResult result =
                extractor.extract("broken.pdf", "application/pdf", "not a pdf".getBytes(StandardCharsets.UTF_8));

        assertThat(result.success()).isFalse();
        assertThat(result.message()).contains("提取失败");
    }

    @Test
    void overLongTextIsTruncatedWithMarker() {
        AttachmentTextExtractor small = new AttachmentTextExtractor(10);
        AttachmentTextExtractor.ExtractionResult result =
                small.extract("long.txt", "text/plain", "0123456789ABCDEF".getBytes(StandardCharsets.UTF_8));

        assertThat(result.success()).isTrue();
        assertThat(result.truncated()).isTrue();
        assertThat(result.text()).startsWith("0123456789").contains("已截断");
    }

    private static byte[] pdfWithText(String text) throws IOException {
        try (PDDocument document = new PDDocument()) {
            PDPage page = new PDPage();
            document.addPage(page);
            try (PDPageContentStream stream = new PDPageContentStream(document, page)) {
                stream.beginText();
                stream.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA), 12);
                stream.newLineAtOffset(50, 700);
                stream.showText(text);
                stream.endText();
            }
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            document.save(out);
            return out.toByteArray();
        }
    }

    private static byte[] emptyPdf() throws IOException {
        try (PDDocument document = new PDDocument()) {
            document.addPage(new PDPage());
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            document.save(out);
            return out.toByteArray();
        }
    }
}

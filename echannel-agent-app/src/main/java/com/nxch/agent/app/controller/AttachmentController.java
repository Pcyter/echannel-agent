package com.nxch.agent.app.controller;

import com.nxch.agent.app.attachment.AttachmentContent;
import com.nxch.agent.app.attachment.AttachmentService;
import com.nxch.agent.app.attachment.AttachmentStorageException;
import com.nxch.agent.app.dto.AttachmentDtos.AttachmentUploadView;
import com.nxch.agent.common.api.ApiResponse;
import com.nxch.agent.common.trace.TraceContext;
import com.nxch.agent.core.attachment.AttachmentRef;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * 对话附件接口：上传（multipart）与按归属用户下载。
 *
 * <p>上传校验类型白名单（图片 png/jpg/jpeg/webp、文档 pdf/txt/md）与大小上限（默认 10 MB）；
 * 下载按请求方用户隔离，附件不存在、已过期或属于他人统一返回 404 可读提示，
 * 不暴露内部存储细节。</p>
 */
@RestController
@RequestMapping("/api/v1")
@Slf4j
public class AttachmentController {

    /** 扩展名白名单。 */
    private static final Map<String, String> EXTENSION_TYPES = Map.of(
            "png", "image/png",
            "jpg", "image/jpeg",
            "jpeg", "image/jpeg",
            "webp", "image/webp",
            "pdf", "application/pdf",
            "txt", "text/plain",
            "md", "text/markdown");

    /** MIME 类型白名单（浏览器未带扩展名或类型归一化用）。 */
    private static final Set<String> ALLOWED_TYPES = Set.of(
            "image/png", "image/jpeg", "image/webp",
            "application/pdf", "text/plain", "text/markdown", "text/x-markdown");

    private static final String URL_PREFIX = "/api/v1/chat/attachments/";

    private final AttachmentService attachmentService;
    private final long maxBytes;

    public AttachmentController(AttachmentService attachmentService,
                                @Value("${agent.attachment.max-bytes:10485760}") long maxBytes) {
        this.attachmentService = attachmentService;
        this.maxBytes = maxBytes > 0 ? maxBytes : 10_485_760L;
    }

    /**
     * POST {@code /api/v1/chat/attachments}：上传附件。
     * 前置条件：请求为 multipart/form-data 且含非空 {@code file}；校验类型白名单与大小上限。
     * 返回 {@code code=0} 与附件标识、文件名、类型与访问地址；校验失败返回 400 可读提示，存储失败返回 500。
     */
    @PostMapping(value = "/chat/attachments", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<ApiResponse<AttachmentUploadView>> upload(@RequestParam("file") MultipartFile file) {
        if (file == null || file.isEmpty()) {
            return ResponseEntity.badRequest().body(ApiResponse.fail(400, "请选择要上传的文件"));
        }
        String originalName = sanitizeName(file.getOriginalFilename());
        if (file.getSize() > maxBytes) {
            return ResponseEntity.badRequest().body(ApiResponse.fail(400, limitMessage()));
        }
        String contentType = resolveContentType(originalName, file.getContentType());
        if (contentType == null) {
            return ResponseEntity.badRequest().body(
                    ApiResponse.fail(400, "不支持的文件类型，仅支持图片（PNG/JPG/WEBP）与文档（PDF/TXT/MD）"));
        }
        try {
            AttachmentRef ref = attachmentService.store(userId(), originalName, contentType, file.getBytes());
            String url = URL_PREFIX + ref.attachmentId();
            log.info("attachment.upload traceId={} userId={} attachmentId={} contentType={} size={}",
                    TraceContext.traceIdOr("-"), userId(), ref.attachmentId(), contentType, file.getSize());
            return ResponseEntity.ok(ApiResponse.ok(
                    new AttachmentUploadView(ref.attachmentId(), ref.fileName(), ref.contentType(),
                            file.getSize(), url)));
        } catch (IOException | AttachmentStorageException e) {
            log.warn("attachment.upload.failed traceId={} userId={}", TraceContext.traceIdOr("-"), userId(), e);
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                    .body(ApiResponse.fail(500, "附件保存失败，请稍后重试"));
        }
    }

    /**
     * GET {@code /api/v1/chat/attachments/{attachmentId}}：按归属用户下载附件。
     * 前置条件：附件属于当前用户且在保留期内；成功返回文件流与对应 Content-Type，
     * 否则返回 404 可读提示（不区分不存在与属于他人）。
     */
    @GetMapping("/chat/attachments/{attachmentId}")
    public ResponseEntity<?> download(@PathVariable String attachmentId) {
        Optional<AttachmentContent> content = attachmentService.load(userId(), attachmentId);
        if (content.isEmpty()) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND)
                    .body(ApiResponse.fail(404, "附件不存在或已过期，请重新上传"));
        }
        AttachmentContent attachment = content.get();
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "inline; filename=\"attachment\"")
                .contentType(MediaType.parseMediaType(attachment.contentType() == null
                        ? MediaType.APPLICATION_OCTET_STREAM_VALUE : attachment.contentType()))
                .body(attachment.data());
    }

    private String limitMessage() {
        long mb = Math.max(1L, maxBytes / (1024L * 1024L));
        return "文件超过大小上限（" + mb + " MB）";
    }

    private static String resolveContentType(String fileName, String declared) {
        String ext = "";
        int dot = fileName.lastIndexOf('.');
        if (dot >= 0 && dot + 1 < fileName.length()) {
            ext = fileName.substring(dot + 1).toLowerCase(Locale.ROOT);
        }
        String byExt = EXTENSION_TYPES.get(ext);
        String normalized = declared == null ? "" : declared.toLowerCase(Locale.ROOT).split(";")[0].trim();
        boolean declaredAllowed = ALLOWED_TYPES.contains(normalized);
        if (byExt != null) {
            return byExt;
        }
        if (declaredAllowed) {
            if (normalized.startsWith("text/")) {
                return "text/plain".equals(normalized) || "text/markdown".equals(normalized)
                        || "text/x-markdown".equals(normalized) ? normalized : normalized;
            }
            return normalized;
        }
        return null;
    }

    private static String sanitizeName(String name) {
        if (name == null || name.isBlank()) {
            return "attachment";
        }
        String trimmed = name.trim();
        int slash = Math.max(trimmed.lastIndexOf('/'), trimmed.lastIndexOf('\\'));
        String base = slash >= 0 ? trimmed.substring(slash + 1) : trimmed;
        return base.isBlank() ? "attachment" : base;
    }

    private static String userId() {
        return TraceContext.userId().orElse("anonymous");
    }
}

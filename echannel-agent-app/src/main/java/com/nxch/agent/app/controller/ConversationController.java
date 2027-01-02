package com.nxch.agent.app.controller;

import com.nxch.agent.app.attachment.AttachmentService;
import com.nxch.agent.app.dto.ConversationDtos.AssistantView;
import com.nxch.agent.app.dto.ConversationDtos.AttachmentView;
import com.nxch.agent.app.dto.ConversationDtos.ConversationDetailView;
import com.nxch.agent.app.dto.ConversationDtos.ConversationPageView;
import com.nxch.agent.app.dto.ConversationDtos.ConversationSummaryView;
import com.nxch.agent.app.dto.ConversationDtos.ConversationTurnView;
import com.nxch.agent.app.dto.ConversationDtos.RenameConversationRequest;
import com.nxch.agent.common.api.ApiResponse;
import com.nxch.agent.common.trace.TraceContext;
import com.nxch.agent.core.attachment.AttachmentRef;
import com.nxch.agent.core.conversation.ConversationHistoryStore;
import com.nxch.agent.core.conversation.ConversationNotFoundException;
import com.nxch.agent.core.conversation.ConversationPage;
import com.nxch.agent.core.conversation.ConversationSummary;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 对话历史接口：列表、详情、重命名、删除。所有查询以请求方用户标识隔离，
 * 响应只暴露用户可理解的字段，不回传对话槽位等内部结构。
 */
@RestController
@RequestMapping("/api/v1")
@Slf4j
public class ConversationController {

    private static final String ATTACHMENT_URL_PREFIX = "/api/v1/chat/attachments/";

    private final ConversationHistoryStore history;
    private final AttachmentService attachmentService;

    @Autowired
    public ConversationController(ConversationHistoryStore history, AttachmentService attachmentService) {
        this.history = history;
        this.attachmentService = attachmentService;
    }

    /** 兼容既有测试装配：无附件服务时历史附件一律按不可用占位返回。 */
    public ConversationController(ConversationHistoryStore history) {
        this(history, null);
    }

    /**
     * GET {@code /api/v1/conversations}：按当前用户分页列出会话摘要。
     * 前置条件：{@code limit} 为页大小，{@code before} 为上一页游标（可空）；用户标识取自
     * {@link TraceContext}，缺失时回落 {@code "anonymous"}。只读，返回 {@code code=0} 与分页视图；
     * 存储不可用时降级为 {@code available=false} 的空页，不报错。
     */
    @GetMapping("/conversations")
    public ApiResponse<ConversationPageView> list(
            @RequestParam(defaultValue = "20") int limit,
            @RequestParam(required = false) Long before) {
        ConversationPage page = history.page(userId(), limit, before);
        List<ConversationSummaryView> items = page.items().stream()
                .map(ConversationSummaryView::from)
                .toList();
        return ApiResponse.ok(new ConversationPageView(items, page.available(), page.nextBefore()));
    }

    /**
     * GET {@code /api/v1/conversations/{sessionId}}：读取当前用户指定会话的摘要与全部轮次。
     * 前置条件：会话属于当前用户且存在；只读，不回传槽位等内部结构。返回 {@code code=0} 与详情视图；
     * 会话不存在抛 {@link ConversationNotFoundException}（全局映射 404），存储异常映射 503，响应不含内部类名。
     */
    @GetMapping("/conversations/{sessionId}")
    public ApiResponse<ConversationDetailView> detail(@PathVariable String sessionId) {
        String userId = userId();
        ConversationSummary summary = history.summary(userId, sessionId)
                .orElseThrow(ConversationNotFoundException::new);
        List<ConversationTurnView> turns = history.load(userId, sessionId).stream()
                .map(turn -> new ConversationTurnView(turn.ts(), turn.user(),
                        AssistantView.from(turn.assistant()),
                        attachmentViews(userId, turn.attachments())))
                .toList();
        return ApiResponse.ok(new ConversationDetailView(summary.sessionId(), summary.title(),
                summary.createdAt(), summary.updatedAt(), summary.turnCount(), turns));
    }

    /**
     * PATCH {@code /api/v1/conversations/{sessionId}}：重命名当前用户的指定会话。
     * 前置条件：标题非空（空标题直接返回 400 且不打下游存储）；会话不存在返回 404。
     * 写操作，返回 {@code code=0} 与更新后的摘要；标题原文不入日志，仅记录写操作结果与拒绝原因。
     */
    @PatchMapping("/conversations/{sessionId}")
    public ResponseEntity<ApiResponse<ConversationSummaryView>> rename(
            @PathVariable String sessionId,
            @RequestBody(required = false) RenameConversationRequest request) {
        String title = request == null ? null : request.title();
        String user = userId();
        try {
            ConversationSummary summary = history.rename(user, sessionId, title);
            log.info("conversation.rename traceId={} sessionId={} userId={} result=ok",
                    TraceContext.traceIdOr("-"), sessionId, user);
            return ResponseEntity.ok(ApiResponse.ok(ConversationSummaryView.from(summary)));
        } catch (ConversationNotFoundException e) {
            throw e;
        } catch (IllegalArgumentException e) {
            String reason = e.getMessage() == null ? "标题不能为空" : e.getMessage();
            log.warn("conversation.rename.invalid traceId={} sessionId={} userId={} reason={}",
                    TraceContext.traceIdOr("-"), sessionId, user, reason);
            return ResponseEntity.badRequest().body(ApiResponse.fail(400, reason));
        }
    }

    /**
     * DELETE {@code /api/v1/conversations/{sessionId}}：删除当前用户的指定会话。
     * 按用户隔离，删除不存在会话亦按幂等成功处理；写操作，返回 {@code code=0} 与 {@code deleted=true}。
     */
    @DeleteMapping("/conversations/{sessionId}")
    public ApiResponse<Map<String, Boolean>> delete(@PathVariable String sessionId) {
        String user = userId();
        history.delete(user, sessionId);
        log.info("conversation.delete traceId={} sessionId={} userId={} result=ok",
                TraceContext.traceIdOr("-"), sessionId, user);
        return ApiResponse.ok(Map.of("deleted", true));
    }

    private static String userId() {
        return TraceContext.userId().orElse("anonymous");
    }

    /** 历史附件引用转视图：附件过期/不可读时 available=false 且 url 为空，前端渲染「附件已过期」占位。 */
    private List<AttachmentView> attachmentViews(String userId, List<AttachmentRef> refs) {
        if (refs == null || refs.isEmpty()) {
            return List.of();
        }
        List<AttachmentView> views = new ArrayList<>(refs.size());
        for (AttachmentRef ref : refs) {
            boolean available = attachmentService != null
                    && attachmentService.exists(userId, ref.attachmentId());
            views.add(new AttachmentView(ref.attachmentId(), ref.fileName(), ref.contentType(),
                    available, available ? ATTACHMENT_URL_PREFIX + ref.attachmentId() : null));
        }
        return List.copyOf(views);
    }
}

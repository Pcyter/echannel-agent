package com.nxch.agent.rdmp.controller;

import com.nxch.agent.rdmp.entity.ReqComment;
import com.nxch.agent.rdmp.service.CommentService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 评论接口（U10，前缀 {@code /api/v1/requirements/{id}/comments}）。
 *
 * <p>依赖 {@link CommentService} 读写需求评论；作者由服务层从 {@code X-User-Id} 取，
 * 新增评论同时写 {@code COMMENT} 历史并记录业务事件日志，本类不重复打点。
 * 需求不存在返回 1001，内容非空且长度不超过 2000。</p>
 */
@RestController
@RequestMapping("/api/v1/requirements/{id}/comments")
public class CommentController {

    private final CommentService commentService;

    public CommentController(CommentService commentService) {
        this.commentService = commentService;
    }

    public record CreateCommentRequest(
            @NotBlank(message = "内容不能为空")
            @Size(max = 2000, message = "内容长度≤2000")
            String content) {
    }

    public record CommentView(Long id, Long requirementId, String content, String author, LocalDateTime createdAt) {
        static CommentView from(ReqComment c) {
            return new CommentView(c.getId(), c.getRequirementId(), c.getContent(), c.getAuthor(), c.getCreatedAt());
        }
    }

    /**
     * U10a GET {@code /api/v1/requirements/{id}/comments}：按时间正序列出该需求的评论。
     * 只读，需求可已归档或删除（审计事实独立存在）；返回 {@code code=0} 与评论视图列表，空列表不视为错误。
     */
    @GetMapping
    public ApiResponse<List<CommentView>> list(@PathVariable long id) {
        return ApiResponse.ok(commentService.list(id).stream().map(CommentView::from).toList());
    }

    /**
     * U10b POST {@code /api/v1/requirements/{id}/comments}：发表评论并写 {@code COMMENT} 历史。
     * 前置条件：需求存在，内容非空且长度不超过 2000；作者取 {@code X-User-Id}，缺失回落匿名。
     * 写操作，返回 {@code code=0} 与新评论视图；需求不存在返回 1001（404），参数非法返回 400。
     */
    @PostMapping
    public ApiResponse<CommentView> create(@PathVariable long id, @Valid @RequestBody CreateCommentRequest req) {
        return ApiResponse.ok(CommentView.from(commentService.create(id, req.content())));
    }
}

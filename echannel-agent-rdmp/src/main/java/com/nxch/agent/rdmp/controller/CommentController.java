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
 * 评论接口（U10，D01/D02）。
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

    /** U10a 评论列表（时间正序） */
    @GetMapping
    public ApiResponse<List<CommentView>> list(@PathVariable long id) {
        return ApiResponse.ok(commentService.list(id).stream().map(CommentView::from).toList());
    }

    /** U10b 发表评论（作者取 X-User-Id；写 COMMENT 历史） */
    @PostMapping
    public ApiResponse<CommentView> create(@PathVariable long id, @Valid @RequestBody CreateCommentRequest req) {
        return ApiResponse.ok(CommentView.from(commentService.create(id, req.content())));
    }
}

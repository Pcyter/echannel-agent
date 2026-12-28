package com.nxch.agent.rdmp.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import java.time.LocalDateTime;

/**
 * 需求评论接口的交互类型（原内嵌于 CommentController，本次归位到 dto 包）。
 * 实体到视图的转换在 {@code rdmp.service.ViewMapper}。
 */
public final class CommentDtos {

    private CommentDtos() {
    }

    public record CreateCommentRequest(
            @NotBlank(message = "内容不能为空")
            @Size(max = 2000, message = "内容长度≤2000")
            String content) {
    }

    public record CommentView(Long id, Long requirementId, String content, String author, LocalDateTime createdAt) {
    }
}

package com.nxch.agent.rdmp.service;

import com.mybatisflex.core.query.QueryWrapper;
import com.nxch.agent.rdmp.entity.ReqComment;
import com.nxch.agent.rdmp.entity.ReqHistory;
import com.nxch.agent.rdmp.entity.ReqRequirement;
import com.nxch.agent.rdmp.mapper.ReqCommentMapper;
import com.nxch.agent.rdmp.mapper.ReqHistoryMapper;
import com.nxch.agent.rdmp.mapper.ReqRequirementMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

import static com.nxch.agent.rdmp.entity.table.ReqCommentTableDef.REQ_COMMENT;
import static com.nxch.agent.rdmp.service.Services.operator;

/**
 * 评论服务：D01 发表 / D02 列表。
 * 口径（ADR-20261213-08）：只校验需求存在；终态需求亦可评论；内容原样存储（BR-10）。
 */
@Service
public class CommentService {

    private static final Logger log = LoggerFactory.getLogger(CommentService.class);

    private final ReqCommentMapper commentMapper;
    private final ReqRequirementMapper requirementMapper;
    private final ReqHistoryMapper historyMapper;

    public CommentService(ReqCommentMapper commentMapper, ReqRequirementMapper requirementMapper,
                          ReqHistoryMapper historyMapper) {
        this.commentMapper = commentMapper;
        this.requirementMapper = requirementMapper;
        this.historyMapper = historyMapper;
    }

    @Transactional
    public ReqComment create(long requirementId, String content) {
        ReqRequirement r = requirementMapper.selectOneById(requirementId);
        if (r == null) {
            log.warn("comment.create 需求不存在 requirementId={} operator={}", requirementId, operator());
            throw new BizException(1001, "需求不存在");
        }
        ReqComment c = new ReqComment();
        c.setRequirementId(requirementId);
        c.setContent(content);
        c.setAuthor(operator());
        commentMapper.insert(c);

        ReqHistory h = new ReqHistory();
        h.setRequirementId(requirementId);
        h.setAction("COMMENT");
        h.setOperator(operator());
        historyMapper.insert(h);
        // 评论正文属于用户内容，只记录长度，不落原文（design D5）
        log.info("comment.create requirementId={} commentId={} operator={} contentLength={}",
                requirementId, c.getId(), operator(), content == null ? 0 : content.length());
        return commentMapper.selectOneById(c.getId());
    }

    public List<ReqComment> list(long requirementId) {
        QueryWrapper qw = QueryWrapper.create()
                .where(REQ_COMMENT.REQUIREMENT_ID.eq(requirementId))
                .orderBy(REQ_COMMENT.CREATED_AT.asc(), REQ_COMMENT.ID.asc());
        return commentMapper.selectListByQuery(qw);
    }

}

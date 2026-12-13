package com.nxch.agent.rdmp.entity;

import com.mybatisflex.annotation.Column;
import com.mybatisflex.annotation.Id;
import com.mybatisflex.annotation.KeyType;
import com.mybatisflex.annotation.Table;

import java.time.LocalDateTime;

/**
 * 评论表 t_req_comment（技术设计 §3.2）。删除为 P2（D03），deleted 列先建好。
 */
@Table("t_req_comment")
public class ReqComment {

    @Id(keyType = KeyType.Auto)
    private Long id;

    private Long requirementId;

    private String content;

    private String author;

    @Column(isLogicDelete = true)
    private Integer deleted;

    @Column(onInsertValue = "NOW(3)")
    private LocalDateTime createdAt;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public Long getRequirementId() { return requirementId; }
    public void setRequirementId(Long requirementId) { this.requirementId = requirementId; }
    public String getContent() { return content; }
    public void setContent(String content) { this.content = content; }
    public String getAuthor() { return author; }
    public void setAuthor(String author) { this.author = author; }
    public Integer getDeleted() { return deleted; }
    public void setDeleted(Integer deleted) { this.deleted = deleted; }
    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }
}

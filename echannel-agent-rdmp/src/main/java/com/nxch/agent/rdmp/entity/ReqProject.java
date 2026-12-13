package com.nxch.agent.rdmp.entity;

import com.mybatisflex.annotation.Column;
import com.mybatisflex.annotation.Id;
import com.mybatisflex.annotation.KeyType;
import com.mybatisflex.annotation.Table;

import java.time.LocalDateTime;

/**
 * 项目表 t_req_project（技术设计 §3.2）。
 * status：1 启用 / 0 归档（冻结）——与需求表的 VARCHAR 状态枚举不同源，注意区分。
 */
@Table("t_req_project")
public class ReqProject {

    @Id(keyType = KeyType.Auto)
    private Long id;

    private String projectCode;

    private String name;

    private String description;

    private String owner;

    private Integer status;

    @Column(isLogicDelete = true)
    private Integer deleted;

    @Column(onInsertValue = "NOW(3)", onUpdateValue = "NOW(3)")
    private LocalDateTime createdAt;

    @Column(onInsertValue = "NOW(3)", onUpdateValue = "NOW(3)")
    private LocalDateTime updatedAt;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public String getProjectCode() { return projectCode; }
    public void setProjectCode(String projectCode) { this.projectCode = projectCode; }
    public String getName() { return name; }
    public void setName(String name) { this.name = name; }
    public String getDescription() { return description; }
    public void setDescription(String description) { this.description = description; }
    public String getOwner() { return owner; }
    public void setOwner(String owner) { this.owner = owner; }
    public Integer getStatus() { return status; }
    public void setStatus(Integer status) { this.status = status; }
    public Integer getDeleted() { return deleted; }
    public void setDeleted(Integer deleted) { this.deleted = deleted; }
    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }
    public LocalDateTime getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(LocalDateTime updatedAt) { this.updatedAt = updatedAt; }
}

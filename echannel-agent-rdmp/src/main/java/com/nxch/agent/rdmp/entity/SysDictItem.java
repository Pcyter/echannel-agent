package com.nxch.agent.rdmp.entity;

import com.mybatisflex.annotation.Column;
import com.mybatisflex.annotation.Id;
import com.mybatisflex.annotation.KeyType;
import com.mybatisflex.annotation.Table;

import java.time.LocalDateTime;

/**
 * 字典项表 t_sys_dict_item（技术设计 §3.2）。BE-04 仅用于 code 校验；完整管理接口 BE-11。
 */
@Table("t_sys_dict_item")
public class SysDictItem {

    @Id(keyType = KeyType.Auto)
    private Long id;

    private String dictType;

    private String itemCode;

    private String itemLabel;

    private Integer sort;

    private String color;

    private Integer status;

    @Column(version = true)
    private Integer version;

    private String remark;

    private String createdBy;

    private String updatedBy;

    @Column(onInsertValue = "NOW(3)", onUpdateValue = "NOW(3)")
    private LocalDateTime createdAt;

    @Column(onInsertValue = "NOW(3)", onUpdateValue = "NOW(3)")
    private LocalDateTime updatedAt;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public String getDictType() { return dictType; }
    public void setDictType(String dictType) { this.dictType = dictType; }
    public String getItemCode() { return itemCode; }
    public void setItemCode(String itemCode) { this.itemCode = itemCode; }
    public String getItemLabel() { return itemLabel; }
    public void setItemLabel(String itemLabel) { this.itemLabel = itemLabel; }
    public Integer getSort() { return sort; }
    public void setSort(Integer sort) { this.sort = sort; }
    public String getColor() { return color; }
    public void setColor(String color) { this.color = color; }
    public Integer getStatus() { return status; }
    public void setStatus(Integer status) { this.status = status; }
    public Integer getVersion() { return version; }
    public void setVersion(Integer version) { this.version = version; }
    public String getRemark() { return remark; }
    public void setRemark(String remark) { this.remark = remark; }
    public String getCreatedBy() { return createdBy; }
    public void setCreatedBy(String createdBy) { this.createdBy = createdBy; }
    public String getUpdatedBy() { return updatedBy; }
    public void setUpdatedBy(String updatedBy) { this.updatedBy = updatedBy; }
    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }
    public LocalDateTime getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(LocalDateTime updatedAt) { this.updatedAt = updatedAt; }
}

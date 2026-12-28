package com.nxch.agent.rdmp.service;

import com.nxch.agent.rdmp.dto.CommentDtos.CommentView;
import com.nxch.agent.rdmp.dto.DictDtos.DictItemView;
import com.nxch.agent.rdmp.dto.DictDtos.DictTypeView;
import com.nxch.agent.rdmp.dto.HistoryDtos.HistoryView;
import com.nxch.agent.rdmp.dto.RequirementDtos.RequirementView;
import com.nxch.agent.rdmp.entity.ReqComment;
import com.nxch.agent.rdmp.entity.ReqHistory;
import com.nxch.agent.rdmp.entity.ReqRequirement;
import com.nxch.agent.rdmp.entity.SysDictItem;
import com.nxch.agent.rdmp.entity.SysDictType;

/**
 * 实体到视图的装配点：dto 包只声明字段与校验注解，转换一律落在这里。
 *
 * <p>按 dto 归位条款（consolidate-modules-and-unify-dto），dto 不得依赖持久层实体，
 * 故原先挂在视图 record 上的 {@code from(entity)} 静态工厂全部搬到本类。</p>
 */
public final class ViewMapper {

    private ViewMapper() {
    }

    public static RequirementView requirement(ReqRequirement r) {
        return new RequirementView(r.getId(), r.getReqCode(), r.getTitle(),
                r.getDescription(), r.getType(), r.getPriority(), r.getStatus(),
                r.getOwner(), r.getReporter(), r.getReviewer(), r.getExpectDate(), r.getAcceptDate(),
                r.getVersion(), r.getCreatedBy(), r.getUpdatedBy(),
                r.getCreatedAt(), r.getUpdatedAt());
    }

    public static CommentView comment(ReqComment c) {
        return new CommentView(c.getId(), c.getRequirementId(), c.getContent(), c.getAuthor(), c.getCreatedAt());
    }

    public static DictTypeView dictType(SysDictType t) {
        return new DictTypeView(t.getId(), t.getDictType(), t.getName(), t.getRemark());
    }

    public static DictItemView dictItem(SysDictItem i) {
        return new DictItemView(i.getId(), i.getDictType(), i.getItemCode(), i.getItemLabel(), i.getSort(),
                i.getColor(), i.getStatus(), i.getVersion(), i.getRemark(),
                i.getCreatedBy(), i.getUpdatedBy(), i.getCreatedAt(), i.getUpdatedAt());
    }

    public static HistoryView history(ReqHistory h) {
        return new HistoryView(h.getId(), h.getAction(), h.getField(), h.getOldValue(), h.getNewValue(),
                h.getRemark(), h.getOperator(), h.getCreatedAt());
    }
}

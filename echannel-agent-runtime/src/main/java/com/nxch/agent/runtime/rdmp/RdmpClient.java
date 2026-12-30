package com.nxch.agent.runtime.rdmp;

import com.nxch.agent.common.api.PageResult;
import com.nxch.agent.runtime.dto.RdmpDtos.CreateRequirementRequest;
import com.nxch.agent.runtime.dto.RdmpDtos.RequirementDetail;
import com.nxch.agent.runtime.dto.RdmpDtos.RequirementView;
import com.nxch.agent.runtime.dto.RdmpDtos.TransitionRequest;

/**
 * 需求平台数据面端口。
 *
 * <p>独立启动时由 HTTP 实现调用需求平台接口；模块化单体中由 app 装配进程内实现，
 * 直接复用需求平台服务层，保留业务校验、错误码与事务语义。</p>
 */
public interface RdmpClient {

    String TOOL_CREATE = "rdmp_requirement_create";
    String TOOL_APPROVE = "rdmp_requirement_approve";
    String TOOL_QUERY = "rdmp_requirement_query";
    String TOOL_REJECT = "rdmp_requirement_reject";

    /** U05 新增需求。 */
    RequirementView create(CreateRequirementRequest body, String userId);

    /** U09 审批流转：approve 固定走审批工具别名，reject 走驳回工具别名。 */
    RequirementView transition(long id, TransitionRequest body, String userId);

    /** U07 详情（审批取 version 用）。 */
    RequirementDetail detail(long id);

    /** U06 分页查询。 */
    PageResult<RequirementView> page(String status, String priority, String type,
                                     String keyword, int page, int size);

    /** U06 分页查询 + 可选需求编码精确过滤（reqCode eq 条件，不退化为标题模糊匹配）。 */
    PageResult<RequirementView> page(String status, String priority, String type,
                                     String keyword, String reqCode, int page, int size);
}

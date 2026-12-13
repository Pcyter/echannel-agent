package com.nxch.agent.rdmp.web;

import com.mybatisflex.core.paginate.Page;
import com.nxch.agent.rdmp.entity.ReqRequirement;
import com.nxch.agent.rdmp.entity.SysDictItem;
import com.nxch.agent.rdmp.service.RequirementService;
import com.nxch.agent.rdmp.web.RequirementDtos.CreateRequirementRequest;
import com.nxch.agent.rdmp.web.RequirementDtos.PageResult;
import com.nxch.agent.rdmp.web.RequirementDtos.RequirementDetail;
import com.nxch.agent.rdmp.web.RequirementDtos.RequirementView;
import com.nxch.agent.rdmp.web.RequirementDtos.TransitionRequest;
import com.nxch.agent.rdmp.web.RequirementDtos.UpdateRequirementRequest;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.util.Map;

/**
 * 需求接口（U05 起，前缀 /api/v1/requirements）。
 */
@RestController
@RequestMapping("/api/v1/requirements")
public class RequirementController {

    private final RequirementService requirementService;

    public RequirementController(RequirementService requirementService) {
        this.requirementService = requirementService;
    }

    /** U05 创建需求（DRAFT + 当日编号 + CREATE 留痕） */
    @PostMapping
    public ApiResponse<RequirementView> create(@Valid @RequestBody CreateRequirementRequest req) {
        ReqRequirement r = requirementService.create(req.projectId(), req.title(), req.description(),
                req.type(), req.priority(), req.owner(), req.reviewer(), req.expectDate());
        return ApiResponse.ok(RequirementView.from(r));
    }

    /** U06 分页过滤查询（size≤100，id 倒序） */
    @GetMapping
    public ApiResponse<PageResult<RequirementView>> page(
            @RequestParam(required = false) Long projectId,
            @RequestParam(required = false) String status,
            @RequestParam(required = false) String priority,
            @RequestParam(required = false) String type,
            @RequestParam(required = false) String keyword,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int size) {
        Page<ReqRequirement> p = requirementService.page(projectId, status, priority, type, keyword, page, size);
        return ApiResponse.ok(new PageResult<>(p.getTotalRow(), (int) p.getPageNumber(), (int) p.getPageSize(),
                p.getRecords().stream().map(RequirementView::from).toList()));
    }

    /** U07 需求详情（字典 label/color 翻译 + version） */
    @GetMapping("/{id}")
    public ApiResponse<RequirementDetail> detail(@PathVariable long id) {
        ReqRequirement r = requirementService.get(id);
        return ApiResponse.ok(toDetail(r));
    }

    /** U08 编辑需求（字段级 diff + 乐观锁 1005 + 终态 1007） */
    @PutMapping("/{id}")
    public ApiResponse<RequirementView> update(@PathVariable long id, @Valid @RequestBody UpdateRequirementRequest req) {
        ReqRequirement r = requirementService.update(id, req.version(), req.title(), req.description(),
                req.type(), req.priority(), req.owner(), req.reviewer(), req.expectDate());
        return ApiResponse.ok(RequirementView.from(r));
    }

    /** U09 状态流转（C01-C05：动作校验/归档拦截/审批软约束/乐观锁/TRANSITION 留痕） */
    @PostMapping("/{id}/transitions")
    public ApiResponse<RequirementView> transition(@PathVariable long id, @Valid @RequestBody TransitionRequest req) {
        ReqRequirement r = requirementService.transition(id, req.action(), req.remark(), req.version());
        return ApiResponse.ok(RequirementView.from(r));
    }

    private RequirementDetail toDetail(ReqRequirement r) {
        return new RequirementDetail(RequirementView.from(r),
                label("REQ_TYPE", r.getType()),
                label("REQ_PRIORITY", r.getPriority()),
                label("REQ_STATUS_LABEL", r.getStatus()));
    }

    private RequirementDetail.LabelColor label(String dictType, String code) {
        if (code == null) {
            return null;
        }
        Map<String, SysDictItem> map = requirementService.dictMap(dictType);
        SysDictItem item = map.get(code);
        if (item == null) {
            return new RequirementDetail.LabelColor(code, code, null); // BR-14 兜底
        }
        return new RequirementDetail.LabelColor(code, item.getItemLabel(), item.getColor());
    }
}

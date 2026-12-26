package com.nxch.agent.rdmp.controller;

import com.mybatisflex.core.paginate.Page;
import com.nxch.agent.rdmp.entity.ReqRequirement;
import com.nxch.agent.rdmp.entity.SysDictItem;
import com.nxch.agent.rdmp.service.RequirementService;
import com.nxch.agent.rdmp.controller.RequirementDtos.CreateRequirementRequest;
import com.nxch.agent.rdmp.controller.RequirementDtos.PageResult;
import com.nxch.agent.rdmp.controller.RequirementDtos.RequirementDetail;
import com.nxch.agent.rdmp.controller.RequirementDtos.RequirementView;
import com.nxch.agent.rdmp.controller.RequirementDtos.TransitionRequest;
import com.nxch.agent.rdmp.controller.RequirementDtos.UpdateRequirementRequest;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * 需求接口（U05–U09，前缀 {@code /api/v1/requirements}）。
 *
 * <p>依赖 {@link RequirementService} 提供创建、分页查询、详情、编辑与状态流转；写操作由服务层
 * 统一处理取号、字段级 diff、状态机校验、乐观锁与历史留痕，并在服务层记录业务事件日志，
 * 本类不重复打点。业务失败通过全局异常处理器映射为可读中文与 1001–1008 业务码。</p>
 */
@RestController
@RequestMapping("/api/v1/requirements")
public class RequirementController {

    private final RequirementService requirementService;

    public RequirementController(RequirementService requirementService) {
        this.requirementService = requirementService;
    }

    /**
     * U05 POST {@code /api/v1/requirements}：创建需求（初始 {@code DRAFT} + 当日编号 + {@code CREATE} 留痕）。
     * 前置条件：标题非空，类型/优先级为启用中的字典编码，日期可空。
     * 写操作，返回 {@code code=0} 与需求视图；非法字典编码返回 1006。
     */
    @PostMapping
    public ApiResponse<RequirementView> create(@Valid @RequestBody CreateRequirementRequest req) {
        ReqRequirement r = requirementService.create(req.title(), req.description(),
                req.type(), req.priority(), req.owner(), req.reviewer(), req.expectDate());
        return ApiResponse.ok(RequirementView.from(r));
    }

    /**
     * U06 GET {@code /api/v1/requirements}：按状态、优先级、类型、关键字与需求编码分页过滤（{@code size≤100}，id 倒序）。
     * {@code reqCode} 为精确匹配（与其它条件为「与」关系），未提供时行为与历史版本一致。只读。
     */
    @GetMapping
    public ApiResponse<PageResult<RequirementView>> page(
            @RequestParam(required = false) String status,
            @RequestParam(required = false) String priority,
            @RequestParam(required = false) String type,
            @RequestParam(required = false) String keyword,
            @RequestParam(required = false) String reqCode,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int size) {
        Page<ReqRequirement> p = requirementService.page(status, priority, type, keyword, reqCode, page, size);
        return ApiResponse.ok(new PageResult<>(p.getTotalRow(), (int) p.getPageNumber(), (int) p.getPageSize(),
                p.getRecords().stream().map(RequirementView::from).toList()));
    }

    /**
     * U07 GET {@code /api/v1/requirements/{id}}：查询需求详情并翻译字典 label/color，附带 {@code version}。
     * 前置条件：需求存在且未删除；只读，返回 {@code code=0} 与详情视图；不存在返回 1001（404）。
     */
    @GetMapping("/{id}")
    public ApiResponse<RequirementDetail> detail(@PathVariable long id) {
        ReqRequirement r = requirementService.get(id);
        return ApiResponse.ok(toDetail(r));
    }

    /**
     * U08 PUT {@code /api/v1/requirements/{id}}：编辑需求（字段级 diff + {@code UPDATE} 历史 + 乐观锁）。
     * 前置条件：请求体含当前 {@code version}，变更后的类型/优先级须命中启用中的字典项。
     * 写操作，返回 {@code code=0} 与更新后的视图；不存在 1001、版本冲突 1005、非法字典 1006、终态禁编辑 1007。
     */
    @PutMapping("/{id}")
    public ApiResponse<RequirementView> update(@PathVariable long id, @Valid @RequestBody UpdateRequirementRequest req) {
        ReqRequirement r = requirementService.update(id, req.version(), req.title(), req.description(),
                req.type(), req.priority(), req.owner(), req.reviewer(), req.expectDate());
        return ApiResponse.ok(RequirementView.from(r));
    }

    /**
     * U09 POST {@code /api/v1/requirements/{id}/transitions}：执行状态流转（动作校验、归档拦截、审批权限、乐观锁与留痕）。
     * 前置条件：请求体含合法 {@code action} 与当前 {@code version}；审批动作仅需求审批人可执行。
     * 写操作，返回 {@code code=0} 与流转后的视图；不存在 1001、终态或非法动作 1002、乐观锁 1005、非审批人 1008。
     */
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

package com.nxch.agent.rdmp.web;

import com.nxch.agent.rdmp.entity.ReqRequirement;
import com.nxch.agent.rdmp.service.RequirementService;
import com.nxch.agent.rdmp.web.RequirementDtos.CreateRequirementRequest;
import com.nxch.agent.rdmp.web.RequirementDtos.RequirementView;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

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
}

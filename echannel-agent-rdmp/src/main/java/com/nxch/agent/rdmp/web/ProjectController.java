package com.nxch.agent.rdmp.web;

import com.nxch.agent.rdmp.entity.ReqProject;
import com.nxch.agent.rdmp.service.ProjectService;
import com.nxch.agent.rdmp.web.ProjectDtos.CreateProjectRequest;
import com.nxch.agent.rdmp.web.ProjectDtos.ProjectDetail;
import com.nxch.agent.rdmp.web.ProjectDtos.ProjectView;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 项目管理接口（U01-U04，功能矩阵 A01-A04）。
 */
@RestController
@RequestMapping("/api/v1/projects")
public class ProjectController {

    private final ProjectService projectService;

    public ProjectController(ProjectService projectService) {
        this.projectService = projectService;
    }

    /** U01 创建项目 */
    @PostMapping
    public ApiResponse<ProjectView> create(@Valid @RequestBody CreateProjectRequest req) {
        ReqProject p = projectService.create(req.projectCode(), req.name(), req.description(), req.owner());
        return ApiResponse.ok(toView(p));
    }

    /** U02 项目列表（含归档，id 倒序） */
    @GetMapping
    public ApiResponse<List<ProjectView>> list() {
        return ApiResponse.ok(projectService.list().stream().map(this::toView).toList());
    }

    /** U03 项目详情（含各状态需求数统计，8 状态全键含 0 值） */
    @GetMapping("/{id}")
    public ApiResponse<ProjectDetail> detail(@PathVariable long id) {
        ReqProject p = projectService.get(id);
        ProjectDetail d = new ProjectDetail(p.getId(), p.getProjectCode(), p.getName(), p.getDescription(),
                p.getOwner(), p.getStatus(), p.getCreatedAt(), p.getUpdatedAt(),
                projectService.statusCounts(id));
        return ApiResponse.ok(d);
    }

    /** U04 归档项目（冻结，status=0，幂等） */
    @PostMapping("/{id}/archive")
    public ApiResponse<ProjectView> archive(@PathVariable long id) {
        return ApiResponse.ok(toView(projectService.archive(id)));
    }

    private ProjectView toView(ReqProject p) {
        return new ProjectView(p.getId(), p.getProjectCode(), p.getName(), p.getDescription(),
                p.getOwner(), p.getStatus(), p.getCreatedAt(), p.getUpdatedAt());
    }
}

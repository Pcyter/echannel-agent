package com.nxch.agent.app.controller;

import com.nxch.agent.app.dto.ModelConfigDtos.ConfigView;
import com.nxch.agent.app.dto.ModelConfigDtos.EnabledRequest;
import com.nxch.agent.app.dto.ModelConfigDtos.EntryRequest;
import com.nxch.agent.app.dto.ModelConfigDtos.ProbeView;
import com.nxch.agent.app.dto.ModelConfigDtos.RoutingRequest;
import com.nxch.agent.app.service.ModelConfigAdminService;
import com.nxch.agent.common.api.ApiResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 模型接入管理接口（{@code /api/v1/admin/models}）：仅管理员可读写，凭证只写不回显。
 */
@RestController
@RequestMapping("/api/v1/admin/models")
@RequiredArgsConstructor
public class ModelConfigAdminController {

    private final ModelConfigAdminService service;

    @GetMapping
    public ApiResponse<ConfigView> list() {
        return ApiResponse.ok(service.view());
    }

    @PostMapping
    public ApiResponse<ConfigView> create(@RequestBody EntryRequest request) {
        return ApiResponse.ok(service.upsert(request));
    }

    @PutMapping("/routing")
    public ApiResponse<ConfigView> saveRouting(@RequestBody RoutingRequest request) {
        return ApiResponse.ok(service.saveRouting(request));
    }

    @PutMapping("/{id}")
    public ApiResponse<ConfigView> update(@PathVariable String id, @RequestBody EntryRequest request) {
        return ApiResponse.ok(service.upsert(withId(request, id)));
    }

    @DeleteMapping("/{id}")
    public ApiResponse<ConfigView> delete(@PathVariable String id) {
        return ApiResponse.ok(service.delete(id));
    }

    @PostMapping("/{id}/enabled")
    public ApiResponse<ConfigView> setEnabled(@PathVariable String id, @RequestBody EnabledRequest request) {
        return ApiResponse.ok(service.setEnabled(id, request.enabled()));
    }

    @PostMapping("/{id}/probe")
    public ApiResponse<ProbeView> probe(@PathVariable String id) {
        return ApiResponse.ok(service.probe(id));
    }

    private static EntryRequest withId(EntryRequest source, String id) {
        return new EntryRequest(id, source.name(), source.protocol(), source.baseUrl(), source.model(),
                source.credential(), source.clearCredential(), source.authStyle(), source.strictOutput(), source.supportsMultimodal(),
                source.connectTimeoutMs(), source.readTimeoutMs(), source.roles(), source.enabled());
    }
}

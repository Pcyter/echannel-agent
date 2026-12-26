package com.nxch.agent.rdmp.controller;

import com.nxch.agent.rdmp.entity.SysDictItem;
import com.nxch.agent.rdmp.entity.SysDictType;
import com.nxch.agent.rdmp.service.DictService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 字典接口（O01–O05，前缀 {@code /api/v1/dicts}）。
 *
 * <p>依赖 {@link DictService} 管理字典类型与字典项；读操作只返回启用中的项（{@code sort} 升序），
 * 写操作由服务层校验编码唯一、单类型 200 上限、引用完整性与乐观锁，并记录业务事件日志，
 * 本类不重复打点。业务失败映射为 1001/1005/1006/1009/1010。</p>
 */
@RestController
@RequestMapping("/api/v1/dicts")
public class DictController {

    private final DictService dictService;

    public DictController(DictService dictService) {
        this.dictService = dictService;
    }

    public record DictTypeView(Long id, String dictType, String name, String remark) {
        static DictTypeView from(SysDictType t) {
            return new DictTypeView(t.getId(), t.getDictType(), t.getName(), t.getRemark());
        }
    }

    public record DictItemView(Long id, String dictType, String itemCode, String itemLabel, Integer sort,
                               String color, Integer status, Integer version, String remark,
                               String createdBy, String updatedBy, LocalDateTime createdAt, LocalDateTime updatedAt) {
        static DictItemView from(SysDictItem i) {
            return new DictItemView(i.getId(), i.getDictType(), i.getItemCode(), i.getItemLabel(), i.getSort(),
                    i.getColor(), i.getStatus(), i.getVersion(), i.getRemark(),
                    i.getCreatedBy(), i.getUpdatedBy(), i.getCreatedAt(), i.getUpdatedAt());
        }
    }

    public record CreateItemRequest(
            @NotBlank @Size(max = 64) String dictType,
            @NotBlank
            @Pattern(regexp = "^[A-Za-z0-9_-]{1,32}$", message = "字典编码须为字母/数字/中划线/下划线，长度≤32")
            String itemCode,
            @NotBlank @Size(max = 128) String itemLabel,
            Integer sort,
            @Size(max = 32) String color,
            @Size(max = 512) String remark) {
    }

    /** 编辑：不含 itemCode——code 稳定不可改（BR-13/H04）。 */
    public record UpdateItemRequest(
            @NotNull Integer version,
            @Size(max = 128) String itemLabel,
            Integer sort,
            @Size(max = 32) String color,
            Integer status,
            @Size(max = 512) String remark) {
    }

    /**
     * O01 GET {@code /api/v1/dicts/types}：列出全部字典类型。
     * 只读，无前置条件；返回 {@code code=0} 与类型视图列表。
     */
    @GetMapping("/types")
    public ApiResponse<List<DictTypeView>> types() {
        return ApiResponse.ok(dictService.listTypes().stream().map(DictTypeView::from).toList());
    }

    /**
     * O02 GET {@code /api/v1/dicts/{type}/items}：查询指定类型的启用字典项（{@code sort} 升序）。
     * 只读；类型不存在返回 1001，存在但无启用项返回 {@code code=0} 与空列表。
     */
    @GetMapping("/{type}/items")
    public ApiResponse<List<DictItemView>> items(@PathVariable String type) {
        return ApiResponse.ok(dictService.listItems(type).stream().map(DictItemView::from).toList());
    }

    /**
     * O03 POST {@code /api/v1/dicts/items}：新增字典项。
     * 前置条件：类型存在、{@code itemCode} 同类型唯一且符合字母数字/中划线/下划线格式、该类型项数未达 200。
     * 写操作，返回 {@code code=0} 与新字典项；类型不存在 1001、编码重复 1010、达上限 1006。
     */
    @PostMapping("/items")
    public ApiResponse<DictItemView> create(@Valid @RequestBody CreateItemRequest req) {
        SysDictItem i = dictService.createItem(req.dictType(), req.itemCode(), req.itemLabel(),
                req.sort(), req.color(), req.remark());
        return ApiResponse.ok(DictItemView.from(i));
    }

    /**
     * O04 PUT {@code /api/v1/dicts/items/{id}}：编辑字典项标签、排序、颜色、状态与备注。
     * 前置条件：请求体含当前 {@code version}；{@code itemCode} 稳定不可改（BR-13/H04）。
     * 写操作，返回 {@code code=0} 与更新后的字典项；不存在 1001、乐观锁冲突 1005。
     */
    @PutMapping("/items/{id}")
    public ApiResponse<DictItemView> update(@PathVariable long id, @Valid @RequestBody UpdateItemRequest req) {
        SysDictItem i = dictService.updateItem(id, req.version(), req.itemLabel(), req.sort(),
                req.color(), req.status(), req.remark());
        return ApiResponse.ok(DictItemView.from(i));
    }

    /**
     * O05 DELETE {@code /api/v1/dicts/items/{id}}：物理删除字典项。
     * 前置条件：该项未被业务数据或历史引用；被引用时须改为停用而非删除。
     * 写操作，返回 {@code code=0}；不存在 1001、已被引用 1009。
     */
    @DeleteMapping("/items/{id}")
    public ApiResponse<Void> delete(@PathVariable long id) {
        dictService.deleteItem(id);
        return ApiResponse.ok();
    }
}

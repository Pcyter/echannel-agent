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
 * 字典接口（O01-O05，H01-H05）。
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

    /** O01 字典类型列表 */
    @GetMapping("/types")
    public ApiResponse<List<DictTypeView>> types() {
        return ApiResponse.ok(dictService.listTypes().stream().map(DictTypeView::from).toList());
    }

    /** O02 查询字典项（启用，sort 升序） */
    @GetMapping("/{type}/items")
    public ApiResponse<List<DictItemView>> items(@PathVariable String type) {
        return ApiResponse.ok(dictService.listItems(type).stream().map(DictItemView::from).toList());
    }

    /** O03 新增字典项（code 唯一 1010 / 200 上限） */
    @PostMapping("/items")
    public ApiResponse<DictItemView> create(@Valid @RequestBody CreateItemRequest req) {
        SysDictItem i = dictService.createItem(req.dictType(), req.itemCode(), req.itemLabel(),
                req.sort(), req.color(), req.remark());
        return ApiResponse.ok(DictItemView.from(i));
    }

    /** O04 编辑字典项（code 不可改，乐观锁 1005） */
    @PutMapping("/items/{id}")
    public ApiResponse<DictItemView> update(@PathVariable long id, @Valid @RequestBody UpdateItemRequest req) {
        SysDictItem i = dictService.updateItem(id, req.version(), req.itemLabel(), req.sort(),
                req.color(), req.status(), req.remark());
        return ApiResponse.ok(DictItemView.from(i));
    }

    /** O05 删除字典项（被引用 1009） */
    @DeleteMapping("/items/{id}")
    public ApiResponse<Void> delete(@PathVariable long id) {
        dictService.deleteItem(id);
        return ApiResponse.ok();
    }
}

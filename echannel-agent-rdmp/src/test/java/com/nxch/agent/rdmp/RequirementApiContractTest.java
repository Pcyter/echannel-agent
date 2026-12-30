package com.nxch.agent.rdmp;

import com.mybatisflex.core.paginate.Page;
import com.nxch.agent.rdmp.entity.ReqRequirement;
import com.nxch.agent.rdmp.entity.SysDictItem;
import com.nxch.agent.rdmp.entity.SysDictType;
import com.nxch.agent.rdmp.service.BizException;
import com.nxch.agent.rdmp.service.DictService;
import com.nxch.agent.rdmp.service.RequirementService;
import com.nxch.agent.rdmp.controller.DictController;
import com.nxch.agent.rdmp.controller.RdmpGlobalExceptionHandler;
import com.nxch.agent.rdmp.controller.RequirementController;
import org.hamcrest.Matchers;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 需求与字典接口的响应契约测试（standalone MockMvc）。
 *
 * <p>锁定控制台依赖的字段名与结构：分页四段式、详情三组 labelColor、创建/流转视图字段、
 * 字典项字段，以及参数校验 1006、乐观锁 1005 两条主要错误路径。
 * 服务层收敛（B3）不得改变这些对外结构。</p>
 */
class RequirementApiContractTest {

    private MockMvc mvc;
    private RequirementService requirementService;
    private DictService dictService;

    @BeforeEach
    void setup() {
        requirementService = mock(RequirementService.class);
        dictService = mock(DictService.class);

        mvc = MockMvcBuilders.standaloneSetup(
                        new RequirementController(requirementService),
                        new DictController(dictService))
                .setControllerAdvice(new RdmpGlobalExceptionHandler())
                .build();
    }

    private static ReqRequirement draft() {
        ReqRequirement r = new ReqRequirement();
        r.setId(7L);
        r.setReqCode("REQ-20261224-001");
        r.setTitle("门户改造");
        r.setStatus("DRAFT");
        r.setVersion(1);
        r.setReporter("rxw");
        r.setCreatedAt(LocalDateTime.parse("2026-12-24T10:00:00"));
        return r;
    }

    @Test
    void 创建需求返回统一信封与视图字段() throws Exception {
        ReqRequirement r = draft();
        when(requirementService.create(anyString(), any(), any(), any(), any(), any(), any())).thenReturn(r);

        mvc.perform(post("/api/v1/requirements")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"门户改造\",\"priority\":\"P1\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.message").value("ok"))
                .andExpect(jsonPath("$.traceId").exists())
                .andExpect(jsonPath("$.data.id").value(7))
                .andExpect(jsonPath("$.data.reqCode").value("REQ-20261224-001"))
                .andExpect(jsonPath("$.data.title").value("门户改造"))
                .andExpect(jsonPath("$.data.status").value("DRAFT"))
                .andExpect(jsonPath("$.data.version").value(1))
                .andExpect(jsonPath("$.data.reporter").value("rxw"));
    }

    @Test
    void 标题为空返回1006且HTTP400() throws Exception {
        mvc.perform(post("/api/v1/requirements")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(1006))
                .andExpect(jsonPath("$.message").value(Matchers.containsString("标题不能为空")));
    }

    @Test
    void 分页返回total_page_size_records四段结构() throws Exception {
        @SuppressWarnings("unchecked")
        Page<ReqRequirement> page = mock(Page.class);
        when(page.getTotalRow()).thenReturn(1L);
        when(page.getPageNumber()).thenReturn(1L);
        when(page.getPageSize()).thenReturn(20L);
        when(page.getRecords()).thenReturn(List.of(draft()));
        // U06：controller 透传 reqCode（未提供为 null，行为与历史一致），stub 与 7 参重载对齐
        when(requirementService.page(any(), any(), any(), any(), any(), anyInt(), anyInt())).thenReturn(page);

        mvc.perform(get("/api/v1/requirements").param("page", "1").param("size", "20"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.total").value(1))
                .andExpect(jsonPath("$.data.page").value(1))
                .andExpect(jsonPath("$.data.size").value(20))
                .andExpect(jsonPath("$.data.records[0].reqCode").value("REQ-20261224-001"));
    }

    @Test
    void 详情返回三组字典标签且缺失项回退编码() throws Exception {
        ReqRequirement r = draft();
        r.setType("FUNC");
        r.setPriority(null);
        r.setStatus("DRAFT");

        SysDictItem typeItem = new SysDictItem();
        typeItem.setDictType("REQ_TYPE");
        typeItem.setItemCode("FUNC");
        typeItem.setItemLabel("功能需求");
        typeItem.setColor("#409EFF");

        when(requirementService.get(7L)).thenReturn(r);
        when(requirementService.dictMap("REQ_TYPE")).thenReturn(Map.of("FUNC", typeItem));
        when(requirementService.dictMap("REQ_PRIORITY")).thenReturn(Map.of());
        when(requirementService.dictMap("REQ_STATUS_LABEL")).thenReturn(Map.of());

        mvc.perform(get("/api/v1/requirements/7"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.requirement.id").value(7))
                .andExpect(jsonPath("$.data.type.code").value("FUNC"))
                .andExpect(jsonPath("$.data.type.label").value("功能需求"))
                .andExpect(jsonPath("$.data.type.color").value("#409EFF"))
                .andExpect(jsonPath("$.data.priority").value(Matchers.nullValue()))
                .andExpect(jsonPath("$.data.status.code").value("DRAFT"))
                .andExpect(jsonPath("$.data.status.label").value("DRAFT"));
    }

    @Test
    void 流转返回新状态与递增版本() throws Exception {
        ReqRequirement r = draft();
        r.setStatus("SCHEDULED");
        r.setVersion(2);
        when(requirementService.transition(eq(7L), eq("submit"), eq("提交"), eq(1))).thenReturn(r);

        mvc.perform(post("/api/v1/requirements/7/transitions")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"action\":\"submit\",\"remark\":\"提交\",\"version\":1}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("SCHEDULED"))
                .andExpect(jsonPath("$.data.version").value(2));
    }

    @Test
    void 编辑乐观锁冲突返回1005且HTTP400() throws Exception {
        when(requirementService.update(eq(7L), eq(1), any(), any(), any(), any(), any(), any(), any()))
                .thenThrow(new BizException(1005, "数据已被他人修改，请刷新后重试"));

        mvc.perform(put("/api/v1/requirements/7")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"version\":1,\"title\":\"改标题\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(1005))
                .andExpect(jsonPath("$.message").value("数据已被他人修改，请刷新后重试"));
    }

    @Test
    void 字典项列表暴露控制台所需字段() throws Exception {
        SysDictItem item = new SysDictItem();
        item.setId(3L);
        item.setDictType("REQ_TYPE");
        item.setItemCode("FUNC");
        item.setItemLabel("功能需求");
        item.setSort(1);
        item.setColor("#409EFF");
        item.setStatus(1);
        item.setVersion(1);
        when(dictService.listItems("REQ_TYPE")).thenReturn(List.of(item));

        mvc.perform(get("/api/v1/dicts/REQ_TYPE/items"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].id").value(3))
                .andExpect(jsonPath("$.data[0].dictType").value("REQ_TYPE"))
                .andExpect(jsonPath("$.data[0].itemCode").value("FUNC"))
                .andExpect(jsonPath("$.data[0].itemLabel").value("功能需求"))
                .andExpect(jsonPath("$.data[0].sort").value(1))
                .andExpect(jsonPath("$.data[0].color").value("#409EFF"))
                .andExpect(jsonPath("$.data[0].status").value(1))
                .andExpect(jsonPath("$.data[0].version").value(1));
    }

    @Test
    void 字典类型列表保留四字段() throws Exception {
        SysDictType type = new SysDictType();
        type.setId(1L);
        type.setDictType("REQ_TYPE");
        type.setName("需求类型");
        type.setRemark("需求分类");
        when(dictService.listTypes()).thenReturn(List.of(type));

        mvc.perform(get("/api/v1/dicts/types"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].id").value(1))
                .andExpect(jsonPath("$.data[0].dictType").value("REQ_TYPE"))
                .andExpect(jsonPath("$.data[0].name").value("需求类型"))
                .andExpect(jsonPath("$.data[0].remark").value("需求分类"));
    }
}

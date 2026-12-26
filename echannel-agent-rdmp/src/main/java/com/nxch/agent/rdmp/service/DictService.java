package com.nxch.agent.rdmp.service;

import com.mybatisflex.core.query.QueryWrapper;
import com.nxch.agent.rdmp.entity.SysDictItem;
import com.nxch.agent.rdmp.entity.SysDictType;
import com.nxch.agent.rdmp.mapper.SysDictItemMapper;
import com.nxch.agent.rdmp.mapper.SysDictTypeMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Map;

import static com.nxch.agent.rdmp.entity.table.SysDictItemTableDef.SYS_DICT_ITEM;
import static com.nxch.agent.rdmp.entity.table.SysDictTypeTableDef.SYS_DICT_TYPE;
import static com.nxch.agent.rdmp.service.Services.checkVersion;
import static com.nxch.agent.rdmp.service.Services.operator;

/**
 * 字典服务：H01 类型列表 / H02 项查询 / H03 新增（1010/200 上限）/ H04 编辑（code 不可改+乐观锁）
 * / H05 删除（引用扫描 1009，ADR-20261213-11）。
 */
@Service
public class DictService {

    private static final Logger log = LoggerFactory.getLogger(DictService.class);

    /** dictType → 引用扫描映射（新增消费字段须同步维护）。 */
    private static final Map<String, String[][]> REFERENCE_SCANS = Map.of(
            // [业务表, 业务列] + [历史列, 历史field]
            "REQ_TYPE", new String[][]{{"t_req_requirement", "type"}, {"history", "type"}},
            "REQ_PRIORITY", new String[][]{{"t_req_requirement", "priority"}, {"history", "priority"}},
            "REQ_STATUS_LABEL", new String[][]{{"t_req_requirement", "status"}, {"history", "status"}}
    );

    private static final int MAX_ITEMS_PER_TYPE = 200;

    private final SysDictTypeMapper typeMapper;
    private final SysDictItemMapper itemMapper;
    private final JdbcTemplate jdbc;

    public DictService(SysDictTypeMapper typeMapper, SysDictItemMapper itemMapper, JdbcTemplate jdbc) {
        this.typeMapper = typeMapper;
        this.itemMapper = itemMapper;
        this.jdbc = jdbc;
    }

    /** O01/H01：启用类型，id 升序。 */
    public List<SysDictType> listTypes() {
        QueryWrapper qw = QueryWrapper.create()
                .where(SYS_DICT_TYPE.STATUS.eq(1))
                .orderBy(SYS_DICT_TYPE.ID.asc());
        return typeMapper.selectListByQuery(qw);
    }

    /** O02/H02：启用项，sort 升序（同 sort 以 id 兜底）。 */
    public List<SysDictItem> listItems(String dictType) {
        ensureTypeExists(dictType);
        QueryWrapper qw = QueryWrapper.create()
                .where(SYS_DICT_ITEM.DICT_TYPE.eq(dictType))
                .and(SYS_DICT_ITEM.STATUS.eq(1))
                .orderBy(SYS_DICT_ITEM.SORT.asc(), SYS_DICT_ITEM.ID.asc());
        return itemMapper.selectListByQuery(qw);
    }

    /** O03/H03：新增。code 同类型唯一（1010）；类型全量 ≤200（Q4）。 */
    public SysDictItem createItem(String dictType, String itemCode, String itemLabel,
                                  Integer sort, String color, String remark) {
        ensureTypeExists(dictType);
        QueryWrapper dup = QueryWrapper.create()
                .where(SYS_DICT_ITEM.DICT_TYPE.eq(dictType))
                .and(SYS_DICT_ITEM.ITEM_CODE.eq(itemCode));
        if (itemMapper.selectCountByQuery(dup) > 0) {
            log.warn("dict.create 编码重复 dictType={} itemCode={} operator={}", dictType, itemCode, operator());
            throw new BizException(1010, "字典编码重复");
        }
        QueryWrapper cnt = QueryWrapper.create().where(SYS_DICT_ITEM.DICT_TYPE.eq(dictType));
        if (itemMapper.selectCountByQuery(cnt) >= MAX_ITEMS_PER_TYPE) {
            log.warn("dict.create 类型项数达上限 dictType={} limit={} operator={}",
                    dictType, MAX_ITEMS_PER_TYPE, operator());
            throw new BizException(1006, "该类型字典项已达上限 " + MAX_ITEMS_PER_TYPE);
        }
        SysDictItem item = new SysDictItem();
        item.setDictType(dictType);
        item.setItemCode(itemCode);
        item.setItemLabel(itemLabel);
        item.setSort(sort == null ? 0 : sort);
        item.setColor(color);
        item.setRemark(remark);
        item.setStatus(1);
        item.setVersion(1);
        item.setCreatedBy(operator());
        item.setUpdatedBy(operator());
        itemMapper.insert(item);
        log.info("dict.create dictType={} itemCode={} id={} operator={}",
                dictType, itemCode, item.getId(), operator());
        return itemMapper.selectOneById(item.getId());
    }

    /** O04/H04：编辑 label/sort/color/status/remark；code 不可改；乐观锁 1005。 */
    public SysDictItem updateItem(long id, Integer version, String itemLabel, Integer sort,
                                  String color, Integer status, String remark) {
        SysDictItem item = getItem(id);
        checkVersion(version, item.getVersion());
        if (itemLabel != null) item.setItemLabel(itemLabel);
        if (sort != null) item.setSort(sort);
        if (color != null) item.setColor(color);
        if (status != null) item.setStatus(status);
        if (remark != null) item.setRemark(remark);
        item.setUpdatedBy(operator());
        int rows = itemMapper.update(item); // @Column(version=true) 乐观锁
        if (rows == 0) {
            log.warn("dict.update 乐观锁冲突 id={} dictType={} itemCode={} version={} operator={}",
                    id, item.getDictType(), item.getItemCode(), version, operator());
            throw new BizException(1005, "数据已被他人修改，请刷新");
        }
        log.info("dict.update id={} dictType={} itemCode={} status={} operator={}",
                id, item.getDictType(), item.getItemCode(), item.getStatus(), operator());
        return getItem(id);
    }

    /** O05/H05：物理删除；被业务或历史引用 → 1009（ADR-20261213-11）。 */
    public void deleteItem(long id) {
        SysDictItem item = getItem(id);
        if (isReferenced(item.getDictType(), item.getItemCode())) {
            log.warn("dict.delete 被引用拒绝 id={} dictType={} itemCode={} operator={}",
                    id, item.getDictType(), item.getItemCode(), operator());
            throw new BizException(1009, "该项已被引用，不可删除（可停用）");
        }
        itemMapper.deleteById(id);
        log.info("dict.delete id={} dictType={} itemCode={} operator={}",
                id, item.getDictType(), item.getItemCode(), operator());
    }

    private boolean isReferenced(String dictType, String code) {
        String[][] scans = REFERENCE_SCANS.get(dictType);
        if (scans == null) {
            return false; // 自定义类型无业务落点
        }
        for (String[] scan : scans) {
            if ("history".equals(scan[0])) {
                String field = scan[1];
                if (field == null) {
                    continue; // 该类型未登记历史字段，跳过历史扫描
                }
                Integer hits = jdbc.queryForObject(
                        "SELECT COUNT(*) FROM t_req_history WHERE field = ? AND (old_value = ? OR new_value = ?)",
                        Integer.class, field, code, code);
                if (hits != null && hits > 0) {
                    return true;
                }
            } else {
                Integer hits = jdbc.queryForObject(
                        "SELECT COUNT(*) FROM " + scan[0] + " WHERE " + scan[1] + " = ?",
                        Integer.class, code);
                if (hits != null && hits > 0) {
                    return true;
                }
            }
        }
        return false;
    }

    private SysDictItem getItem(long id) {
        SysDictItem item = itemMapper.selectOneById(id);
        if (item == null) {
            log.warn("dict.get 未命中 id={} operator={}", id, operator());
            throw new BizException(1001, "字典项不存在");
        }
        return item;
    }

    private void ensureTypeExists(String dictType) {
        QueryWrapper qw = QueryWrapper.create()
                .where(SYS_DICT_TYPE.DICT_TYPE.eq(dictType))
                .and(SYS_DICT_TYPE.STATUS.eq(1));
        if (typeMapper.selectCountByQuery(qw) == 0) {
            throw new BizException(1001, "字典类型不存在: " + dictType);
        }
    }

}

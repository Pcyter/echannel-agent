package com.nxch.agent.common.api;

import java.util.List;

/**
 * 全项目唯一的分页结果：字段取自 rdmp 既有实现，runtime 的镜像副本改为引用本类。
 *
 * @param total   总条数
 * @param page    页码（从 1 开始）
 * @param size    每页条数
 * @param records 当前页数据
 */
public record PageResult<T>(long total, int page, int size, List<T> records) {
}

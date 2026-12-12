package com.nxch.agent.core.guard;

/**
 * 数据分级。出网决策的唯一依据。
 */
public enum DataClass {
    /** 无个人信息、无业务标识，允许直接出网 */
    L0,
    /** 含个人信息或业务标识，脱敏后允许出网 */
    L1,
    /** 密钥、token 原文、证件号、配置密文，禁止出网 */
    L2
}

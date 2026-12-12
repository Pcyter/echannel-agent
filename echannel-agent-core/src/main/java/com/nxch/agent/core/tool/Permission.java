package com.nxch.agent.core.tool;

/**
 * 工具权限级别。默认拒绝：未显式注册并授权的工具不可调用。
 */
public enum Permission {
    /** 只读访问，不改变任何状态 */
    READ_ONLY,
    /** 写操作，必须经人工审批 */
    WRITE,
    /** 外部调用（第三方系统、密钥计算等），必须在沙箱内执行 */
    EXTERNAL
}

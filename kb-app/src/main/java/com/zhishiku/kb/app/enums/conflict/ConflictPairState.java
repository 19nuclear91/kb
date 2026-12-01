package com.zhishiku.kb.app.enums.conflict;

/** 主文档与一份参考文档组成的比较对执行状态。 */
public enum ConflictPairState {
    PENDING,
    RUNNING,
    COMPLETED,
    UNAVAILABLE,
    FAILED,
    CANCELLED
}

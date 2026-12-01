package com.zhishiku.kb.common.enums.conflict;

/** 模型调用用量确定性状态；UNKNOWN 不得按零处理。 */
public enum ConflictUsageStatus {
    NOT_INVOKED,
    KNOWN,
    UNKNOWN
}

package com.zhishiku.kb.app.enums.conflict;

/** 按固定来源在读取时计算的历史结果新鲜度。 */
public enum ConflictFreshness {
    CURRENT,
    NEEDS_RECHECK,
    UNVERIFIABLE
}

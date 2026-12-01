package com.zhishiku.kb.common.enums.conflict;

/** 单对额度收尾状态，与分析生成终态独立。 */
public enum ConflictSettlementStatus {
    NOT_REQUIRED,
    RESERVED,
    PENDING,
    SETTLED,
    REVIEW
}

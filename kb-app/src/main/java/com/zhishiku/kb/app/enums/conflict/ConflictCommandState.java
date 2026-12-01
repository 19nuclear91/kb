package com.zhishiku.kb.app.enums.conflict;

/** 写入命令回执状态，不表示检查生成或额度结算状态。 */
public enum ConflictCommandState {
    ACCEPTED,
    COMPLETED,
    REJECTED,
    CONTENT_ERASED
}

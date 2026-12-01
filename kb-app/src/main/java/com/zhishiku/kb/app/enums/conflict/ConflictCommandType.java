package com.zhishiku.kb.app.enums.conflict;

/** 个人检查记录支持幂等回执的写入操作。 */
public enum ConflictCommandType {
    CREATE,
    CANCEL,
    DELETE_CONTENT,
    SAVE_REVIEW
}

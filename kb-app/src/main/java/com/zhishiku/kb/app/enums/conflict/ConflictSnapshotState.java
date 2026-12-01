package com.zhishiku.kb.app.enums.conflict;

/** 来源结构快照的准入状态；不可用时不持久化伪造内容摘要。 */
public enum ConflictSnapshotState {
    AVAILABLE,
    MISSING,
    TRUNCATED,
    EMPTY,
    TOO_LARGE,
    INVALID
}

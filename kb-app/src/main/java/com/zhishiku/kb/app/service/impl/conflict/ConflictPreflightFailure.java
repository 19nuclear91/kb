package com.zhishiku.kb.app.service.impl.conflict;

/** 执行准入失败的固定分类，不包含材料正文、摘要或底层异常。 */
public final class ConflictPreflightFailure extends RuntimeException {
    public enum Reason {
        EXECUTION_NOT_READY,
        SOURCE_CHANGED,
        DEPENDENCY_UNAVAILABLE
    }

    private final Reason reason;

    public ConflictPreflightFailure(Reason reason) {
        super("冲突检查执行前置条件未满足");
        this.reason = reason;
    }

    public Reason reason() {
        return reason;
    }
}

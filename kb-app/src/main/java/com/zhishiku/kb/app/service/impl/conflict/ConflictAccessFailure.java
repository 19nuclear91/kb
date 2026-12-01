package com.zhishiku.kb.app.service.impl.conflict;

import com.zhishiku.kb.app.enums.conflict.ConflictErrorCode;

/** 冲突检查鉴权失败，仅携带固定错误码和 HTTP 状态，不包含资料信息。 */
public final class ConflictAccessFailure extends RuntimeException {
    private final ConflictErrorCode errorCode;
    private final int httpStatus;

    public ConflictAccessFailure(ConflictErrorCode errorCode, int httpStatus) {
        super("冲突检查请求无法完成");
        this.errorCode = errorCode;
        this.httpStatus = httpStatus;
    }

    public ConflictErrorCode errorCode() {
        return errorCode;
    }

    public int httpStatus() {
        return httpStatus;
    }
}

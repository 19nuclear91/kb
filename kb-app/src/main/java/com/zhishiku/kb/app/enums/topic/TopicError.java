package com.zhishiku.kb.app.enums.topic;

/** 固定专题错误，不携带资源存在性或远端诊断信息。 */
public enum TopicError {
    INVALID_INPUT(400, "专题请求参数无效"),
    UNAVAILABLE_TARGET(404, "专题或所选资源不可访问"),
    CONFLICT(409, "专题请求与原意图不一致"),
    TOPIC_CONTEXT_CHANGED(409, "专题上下文已变化，请重新提问"),
    PAYLOAD_TOO_LARGE(413, "专题请求过大"),
    TOPIC_UNAVAILABLE(503, "专题功能暂不可用"),
    PROTOCOL_UNSUPPORTED(503, "专题协议暂不可用");

    private final int status;
    private final String message;

    TopicError(int status, String message) {
        this.status = status;
        this.message = message;
    }

    public int status() {
        return status;
    }

    public String message() {
        return message;
    }
}

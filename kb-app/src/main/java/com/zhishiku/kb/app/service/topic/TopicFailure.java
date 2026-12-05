package com.zhishiku.kb.app.service.topic;

import com.zhishiku.kb.app.enums.topic.TopicError;
import com.zhishiku.kb.common.api.ApiException;

/** 带固定安全代码的专题业务拒绝。 */
public final class TopicFailure extends ApiException {
    private final TopicError code;

    public TopicFailure(TopicError code) {
        super(code.message());
        this.code = code;
    }

    public TopicError code() {
        return code;
    }

    @Override
    public int httpStatus() {
        return code.status();
    }
}

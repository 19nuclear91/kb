package com.zhishiku.kb.ai.service.topic;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/** 已确认的上下文变化；不携带来源名称或远端错误正文。 */
public final class TopicContextChangedException extends ResponseStatusException {
    public static final String CODE = "TOPIC_CONTEXT_CHANGED";
    public static final String MESSAGE = "专题上下文已变化，请重新提问。";

    public TopicContextChangedException() {
        super(HttpStatus.CONFLICT, MESSAGE);
    }
}

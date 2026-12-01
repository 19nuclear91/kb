package com.zhishiku.kb.app.domain.dto.conflict;

/** 创建事务提交后启动检查的内部事件；不承载会话令牌或资料内容。 */
public record ConflictAcceptedEvent(
        long checkId
) {
}

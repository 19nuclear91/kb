package com.zhishiku.kb.common.config;

import lombok.Getter;
import lombok.Setter;

/** 专题默认关闭；创建上限可下调，已保存范围仍按硬上限读取。 */
@Getter
@Setter
public class TopicSettings {
    public static final int MAX_SPACES = 5;
    public static final int MAX_DOCUMENTS = 50;

    private boolean enabled;
    private int maxSpaces = MAX_SPACES;
    private int maxDocuments = MAX_DOCUMENTS;

    public void validate(boolean conversationEnabled) {
        if (enabled && !conversationEnabled) {
            throw new IllegalArgumentException("启用专题必须先启用多轮会话");
        }
        if (maxSpaces < 1 || maxSpaces > MAX_SPACES || maxDocuments < 1 || maxDocuments > MAX_DOCUMENTS) {
            throw new IllegalArgumentException("专题数量限制超出允许范围");
        }
    }
}

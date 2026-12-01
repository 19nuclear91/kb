package com.zhishiku.kb.common.review;

/** 候选、模型来源、评论目标及冲突检查来源不能共用放行语义。 */
public enum VersionAccessPurpose {
    INTERACTIVE, MODEL_SOURCE, COMMENT_TARGET, CONFLICT_SOURCE
}

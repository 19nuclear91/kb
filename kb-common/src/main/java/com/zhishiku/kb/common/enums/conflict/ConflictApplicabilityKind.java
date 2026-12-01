package com.zhishiku.kb.common.enums.conflict;

/** 来源截止日期声明类型；生效日可独立声明，未声明不推断为长期有效。 */
public enum ConflictApplicabilityKind {
    UNDECLARED,
    OPEN_ENDED,
    DATE
}

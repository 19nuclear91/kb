package com.zhishiku.kb.app.auth.model;

/**
 * 角色绑定的无锁键快照，用于按既有顺序获取用户生命周期锁和角色行锁。
 */
public record AuthorizationReviewRoleBindingKey(
        long userId,
        long roleId
) {
}

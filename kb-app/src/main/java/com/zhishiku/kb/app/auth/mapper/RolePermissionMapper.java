package com.zhishiku.kb.app.auth.mapper;

import com.zhishiku.kb.app.auth.model.RoleRecord;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.List;

/**
 * 功能权限事实，与资源 ACL 查询分离。
 */
@Mapper
public interface RolePermissionMapper {
    @Select("SELECT id, code, name FROM sys_role WHERE id = #{roleId} FOR UPDATE")
    RoleRecord lockRole(@Param("roleId") long roleId);

    @Update("UPDATE sys_role SET name = #{name} WHERE id = #{roleId}")
    int renameRole(@Param("roleId") long roleId, @Param("name") String name);

    @Delete("DELETE FROM sys_role WHERE id = #{roleId}")
    int deleteRole(@Param("roleId") long roleId);

    @Select("SELECT count(*) FROM sys_user_role WHERE role_id = #{roleId}")
    long countBoundUsers(@Param("roleId") long roleId);

    @Select("""
            SELECT (SELECT count(*) FROM kb_space_acl WHERE principal_type = 2 AND principal_id = #{roleId})
                 + (SELECT count(*) FROM kb_document_acl WHERE principal_type = 2 AND principal_id = #{roleId})
            """)
    long countAclReferences(@Param("roleId") long roleId);

    @Insert("""
            INSERT INTO sys_role_permission (role_id, permission) VALUES (#{roleId}, #{permission})
            ON CONFLICT DO NOTHING
            """)
    int grantPermission(@Param("roleId") long roleId, @Param("permission") String permission);

    @Delete("DELETE FROM sys_role_permission WHERE role_id = #{roleId} AND permission = #{permission}")
    int revokePermission(@Param("roleId") long roleId, @Param("permission") String permission);

    /**
     * 角色首次进入管理复核范围时，为尚有效的现存用户绑定建立迁移后同口径的 180 天首轮基线。
     * 复核历史时间保留；绑定修订递增，使已有读取回执不能覆盖新的范围事实。
     */
    @Select("""
            WITH candidates AS MATERIALIZED (
                SELECT ur.grant_id, ur.expires_at, ur.review_due_at AS before_review_due_at
                  FROM sys_user_role ur
                 WHERE ur.role_id = #{roleId}
                   AND (ur.expires_at IS NULL OR ur.expires_at > statement_timestamp())
                 FOR UPDATE
            ), updated AS (
                UPDATE sys_user_role ur
                   SET review_due_at = LEAST(statement_timestamp() + INTERVAL '180 days',
                       COALESCE(ur.expires_at, 'infinity'::timestamptz)),
                       revision = ur.revision + 1
                  FROM candidates c
                 WHERE ur.grant_id = c.grant_id
                RETURNING ur.grant_id, ur.revision, ur.expires_at, ur.review_due_at
            ), events AS (
                INSERT INTO sys_authorization_review_event
                    (source_kind, source_grant_id, source_revision, actor_user_id, operation_scope, request_id,
                     action, occurred_at, before_expires_at, after_expires_at,
                     before_review_due_at, after_review_due_at)
                SELECT 'USER_ROLE', u.grant_id, u.revision, #{actorUserId}, #{operationScope}, #{requestId},
                       'SCOPE_ENTERED', statement_timestamp(), c.expires_at, u.expires_at,
                       c.before_review_due_at, u.review_due_at
                  FROM updated u JOIN candidates c ON c.grant_id = u.grant_id
                RETURNING id
            )
            SELECT count(*) FROM events
            """)
    int initializeManagementReviewBaseline(
            @Param("roleId")
            long roleId,
            @Param("actorUserId")
            long actorUserId,
            @Param("operationScope")
            String operationScope,
            @Param("requestId")
            String requestId
    );

    @Select("""
            SELECT DISTINCT rp.permission
              FROM sys_user u
              JOIN sys_user_role ur ON ur.user_id = u.id
              JOIN sys_role_permission rp ON rp.role_id = ur.role_id
             WHERE u.id = #{userId} AND u.enabled = true
               AND (ur.expires_at IS NULL OR ur.expires_at > statement_timestamp())
             ORDER BY rp.permission
            """)
    List<String> findUserPermissions(@Param("userId") long userId);

    @Select("SELECT permission FROM sys_role_permission WHERE role_id = #{roleId} ORDER BY permission")
    List<String> findRolePermissions(@Param("roleId") long roleId);

    @Select("SELECT DISTINCT permission FROM sys_role_permission ORDER BY permission")
    List<String> findAllPermissionCodes();

    @Select("""
            SELECT rp.permission FROM sys_role_permission rp
              JOIN sys_role r ON r.id = rp.role_id
             WHERE r.code = #{code} ORDER BY rp.permission
            """)
    List<String> findPermissionsByRoleCode(@Param("code") String code);
}

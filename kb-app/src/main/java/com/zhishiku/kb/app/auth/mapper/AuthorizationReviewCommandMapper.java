package com.zhishiku.kb.app.auth.mapper;

import com.zhishiku.kb.app.auth.model.AuthorizationReviewGrant;
import com.zhishiku.kb.app.auth.model.AuthorizationReviewRoleBindingKey;
import org.apache.ibatis.annotations.Arg;
import org.apache.ibatis.annotations.ConstructorArgs;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.OffsetDateTime;
import java.util.List;

/**
 * 锁定单条授权来源并在同一事务中更新复核事实、撤销来源或追加不可变事件。
 */
@Mapper
public interface AuthorizationReviewCommandMapper {
    @Select("SELECT 1 FROM pg_advisory_xact_lock(hashtextextended(#{key}, 0))")
    int lockRequest(
            @Param("key")
            String key
    );

    @Select("SELECT id FROM kb_space WHERE id = #{spaceId} FOR UPDATE")
    Long lockSpace(
            @Param("spaceId")
            long spaceId
    );

    @Select("""
            SELECT d.space_id
              FROM kb_document d
             WHERE d.id = #{documentId} AND d.status <> 'deleted'
             FOR UPDATE
            """)
    Long lockCurrentDocumentSpace(
            @Param("documentId")
            long documentId
    );

    @Select("SELECT user_id, role_id FROM sys_user_role WHERE grant_id = #{grantId}")
    @ConstructorArgs({
            @Arg(column = "user_id", javaType = long.class),
            @Arg(column = "role_id", javaType = long.class)
    })
    AuthorizationReviewRoleBindingKey findRoleBindingKeyByGrantId(
            @Param("grantId")
            long grantId
    );

    @Select("""
            SELECT 'SPACE_ACL' AS authorization_type, a.id AS grant_id, a.revision,
                   a.space_id, NULL::bigint AS document_id, NULL::bigint AS user_id,
                   NULL::bigint AS role_id, a.principal_type AS principal_type_code,
                   a.principal_id, a.permission, a.expires_at, a.review_due_at, a.last_reviewed_at,
                   (a.expires_at IS NULL OR a.expires_at > statement_timestamp()) AS active,
                   CASE
                     WHEN a.review_due_at <= statement_timestamp() THEN 'REVIEW_DUE'
                     WHEN a.review_due_at <= statement_timestamp() + (#{upcomingWindowDays} * INTERVAL '1 day')
                       OR (a.expires_at IS NOT NULL AND a.expires_at <= statement_timestamp()
                           + (#{upcomingWindowDays} * INTERVAL '1 day')) THEN 'UPCOMING_REVIEW'
                     WHEN a.last_reviewed_at IS NOT NULL THEN 'CONFIRMED'
                     ELSE 'PENDING'
                   END AS review_status
              FROM kb_space_acl a
             WHERE a.id = #{grantId}
             FOR UPDATE OF a
            """)
    @ConstructorArgs({
            @Arg(column = "authorization_type", javaType = String.class),
            @Arg(column = "grant_id", javaType = long.class),
            @Arg(column = "revision", javaType = long.class),
            @Arg(column = "space_id", javaType = Long.class),
            @Arg(column = "document_id", javaType = Long.class),
            @Arg(column = "user_id", javaType = Long.class),
            @Arg(column = "role_id", javaType = Long.class),
            @Arg(column = "principal_type_code", javaType = Short.class),
            @Arg(column = "principal_id", javaType = Long.class),
            @Arg(column = "permission", javaType = String.class),
            @Arg(column = "expires_at", javaType = OffsetDateTime.class),
            @Arg(column = "review_due_at", javaType = OffsetDateTime.class),
            @Arg(column = "last_reviewed_at", javaType = OffsetDateTime.class),
            @Arg(column = "active", javaType = boolean.class),
            @Arg(column = "review_status", javaType = String.class)
    })
    AuthorizationReviewGrant lockSpaceGrant(
            @Param("grantId")
            long grantId,
            @Param("upcomingWindowDays")
            int upcomingWindowDays
    );

    @Select("""
            SELECT 'DOCUMENT_ACL' AS authorization_type, a.id AS grant_id, a.revision,
                   d.space_id, d.id AS document_id, NULL::bigint AS user_id,
                   NULL::bigint AS role_id, a.principal_type AS principal_type_code,
                   a.principal_id, a.permission, a.expires_at, a.review_due_at, a.last_reviewed_at,
                   (a.expires_at IS NULL OR a.expires_at > statement_timestamp()) AS active,
                   CASE
                     WHEN a.review_due_at <= statement_timestamp() THEN 'REVIEW_DUE'
                     WHEN a.review_due_at <= statement_timestamp() + (#{upcomingWindowDays} * INTERVAL '1 day')
                       OR (a.expires_at IS NOT NULL AND a.expires_at <= statement_timestamp()
                           + (#{upcomingWindowDays} * INTERVAL '1 day')) THEN 'UPCOMING_REVIEW'
                     WHEN a.last_reviewed_at IS NOT NULL THEN 'CONFIRMED'
                     ELSE 'PENDING'
                   END AS review_status
              FROM kb_document_acl a
               JOIN kb_document d ON d.id = a.doc_id AND d.status <> 'deleted'
             WHERE a.id = #{grantId}
             FOR UPDATE OF a, d
            """)
    @ConstructorArgs({
            @Arg(column = "authorization_type", javaType = String.class),
            @Arg(column = "grant_id", javaType = long.class),
            @Arg(column = "revision", javaType = long.class),
            @Arg(column = "space_id", javaType = Long.class),
            @Arg(column = "document_id", javaType = Long.class),
            @Arg(column = "user_id", javaType = Long.class),
            @Arg(column = "role_id", javaType = Long.class),
            @Arg(column = "principal_type_code", javaType = Short.class),
            @Arg(column = "principal_id", javaType = Long.class),
            @Arg(column = "permission", javaType = String.class),
            @Arg(column = "expires_at", javaType = OffsetDateTime.class),
            @Arg(column = "review_due_at", javaType = OffsetDateTime.class),
            @Arg(column = "last_reviewed_at", javaType = OffsetDateTime.class),
            @Arg(column = "active", javaType = boolean.class),
            @Arg(column = "review_status", javaType = String.class)
    })
    AuthorizationReviewGrant lockDocumentGrant(
            @Param("grantId")
            long grantId,
            @Param("upcomingWindowDays")
            int upcomingWindowDays
    );

    @Select("""
            <script>
            SELECT 'USER_ROLE' AS authorization_type, ur.grant_id, ur.revision,
                   NULL::bigint AS space_id, NULL::bigint AS document_id, ur.user_id, ur.role_id,
                   NULL::smallint AS principal_type_code, NULL::bigint AS principal_id,
                   NULL::text AS permission, ur.expires_at, ur.review_due_at, ur.last_reviewed_at,
                   (ur.expires_at IS NULL OR ur.expires_at > statement_timestamp()) AS active,
                   CASE
                     WHEN ur.review_due_at &lt;= statement_timestamp() THEN 'REVIEW_DUE'
                     WHEN ur.review_due_at &lt;= statement_timestamp() + (#{upcomingWindowDays} * INTERVAL '1 day')
                       OR (ur.expires_at IS NOT NULL AND ur.expires_at &lt;= statement_timestamp()
                           + (#{upcomingWindowDays} * INTERVAL '1 day')) THEN 'UPCOMING_REVIEW'
                     WHEN ur.last_reviewed_at IS NOT NULL THEN 'CONFIRMED'
                     ELSE 'PENDING'
                   END AS review_status
              FROM sys_user_role ur
             WHERE ur.grant_id = #{grantId}
               AND EXISTS (
                   SELECT 1 FROM sys_role_permission rp
                    WHERE rp.role_id = ur.role_id AND rp.permission IN
                    <foreach collection="managementPermissionCodes" item="permission" open="(" separator="," close=")">
                        #{permission}
                    </foreach>
               )
             FOR UPDATE OF ur
            </script>
            """)
    @ConstructorArgs({
            @Arg(column = "authorization_type", javaType = String.class),
            @Arg(column = "grant_id", javaType = long.class),
            @Arg(column = "revision", javaType = long.class),
            @Arg(column = "space_id", javaType = Long.class),
            @Arg(column = "document_id", javaType = Long.class),
            @Arg(column = "user_id", javaType = Long.class),
            @Arg(column = "role_id", javaType = Long.class),
            @Arg(column = "principal_type_code", javaType = Short.class),
            @Arg(column = "principal_id", javaType = Long.class),
            @Arg(column = "permission", javaType = String.class),
            @Arg(column = "expires_at", javaType = OffsetDateTime.class),
            @Arg(column = "review_due_at", javaType = OffsetDateTime.class),
            @Arg(column = "last_reviewed_at", javaType = OffsetDateTime.class),
            @Arg(column = "active", javaType = boolean.class),
            @Arg(column = "review_status", javaType = String.class)
    })
    AuthorizationReviewGrant lockUserRoleGrant(
            @Param("grantId")
            long grantId,
            @Param("managementPermissionCodes")
            List<String> managementPermissionCodes,
            @Param("upcomingWindowDays")
            int upcomingWindowDays
    );

    @Update("""
            UPDATE kb_space_acl
               SET last_reviewed_at = statement_timestamp(),
                   review_due_at = LEAST(statement_timestamp() + (#{reviewCycleDays} * INTERVAL '1 day'),
                       COALESCE(expires_at, 'infinity'::timestamptz)),
                   revision = revision + 1
             WHERE id = #{grantId} AND revision = #{expectedRevision}
               AND (expires_at IS NULL OR expires_at > statement_timestamp())
            """)
    int confirmSpaceGrant(
            @Param("grantId")
            long grantId,
            @Param("expectedRevision")
            long expectedRevision,
            @Param("reviewCycleDays")
            int reviewCycleDays
    );

    @Update("""
            UPDATE kb_space_acl
               SET review_due_at = LEAST(statement_timestamp() + (#{reviewCycleDays} * INTERVAL '1 day'),
                   COALESCE(expires_at, 'infinity'::timestamptz)),
                   revision = revision + 1
             WHERE id = #{grantId} AND revision = #{expectedRevision}
               AND (expires_at IS NULL OR expires_at > statement_timestamp())
            """)
    int changeSpaceReviewCycle(
            @Param("grantId")
            long grantId,
            @Param("expectedRevision")
            long expectedRevision,
            @Param("reviewCycleDays")
            int reviewCycleDays
    );

    @Update("""
            UPDATE kb_document_acl
               SET last_reviewed_at = statement_timestamp(),
                   review_due_at = LEAST(statement_timestamp() + (#{reviewCycleDays} * INTERVAL '1 day'),
                       COALESCE(expires_at, 'infinity'::timestamptz)),
                   revision = revision + 1
             WHERE id = #{grantId} AND revision = #{expectedRevision}
               AND (expires_at IS NULL OR expires_at > statement_timestamp())
               AND EXISTS (SELECT 1 FROM kb_document d
                            WHERE d.id = kb_document_acl.doc_id AND d.status <> 'deleted')
            """)
    int confirmDocumentGrant(
            @Param("grantId")
            long grantId,
            @Param("expectedRevision")
            long expectedRevision,
            @Param("reviewCycleDays")
            int reviewCycleDays
    );

    @Update("""
            UPDATE kb_document_acl
               SET review_due_at = LEAST(statement_timestamp() + (#{reviewCycleDays} * INTERVAL '1 day'),
                   COALESCE(expires_at, 'infinity'::timestamptz)),
                   revision = revision + 1
             WHERE id = #{grantId} AND revision = #{expectedRevision}
               AND (expires_at IS NULL OR expires_at > statement_timestamp())
               AND EXISTS (SELECT 1 FROM kb_document d
                            WHERE d.id = kb_document_acl.doc_id AND d.status <> 'deleted')
            """)
    int changeDocumentReviewCycle(
            @Param("grantId")
            long grantId,
            @Param("expectedRevision")
            long expectedRevision,
            @Param("reviewCycleDays")
            int reviewCycleDays
    );

    @Update("""
            UPDATE sys_user_role
               SET last_reviewed_at = statement_timestamp(),
                   review_due_at = LEAST(statement_timestamp() + (#{reviewCycleDays} * INTERVAL '1 day'),
                       COALESCE(expires_at, 'infinity'::timestamptz)),
                   revision = revision + 1
             WHERE grant_id = #{grantId} AND revision = #{expectedRevision}
               AND (expires_at IS NULL OR expires_at > statement_timestamp())
            """)
    int confirmUserRoleGrant(
            @Param("grantId")
            long grantId,
            @Param("expectedRevision")
            long expectedRevision,
            @Param("reviewCycleDays")
            int reviewCycleDays
    );

    @Update("""
            UPDATE sys_user_role
               SET review_due_at = LEAST(statement_timestamp() + (#{reviewCycleDays} * INTERVAL '1 day'),
                   COALESCE(expires_at, 'infinity'::timestamptz)),
                   revision = revision + 1
             WHERE grant_id = #{grantId} AND revision = #{expectedRevision}
               AND (expires_at IS NULL OR expires_at > statement_timestamp())
            """)
    int changeUserRoleReviewCycle(
            @Param("grantId")
            long grantId,
            @Param("expectedRevision")
            long expectedRevision,
            @Param("reviewCycleDays")
            int reviewCycleDays
    );

    @Delete("DELETE FROM kb_space_acl WHERE id = #{grantId} AND revision = #{expectedRevision}")
    int revokeSpaceGrant(
            @Param("grantId")
            long grantId,
            @Param("expectedRevision")
            long expectedRevision
    );

    @Delete("DELETE FROM kb_document_acl WHERE id = #{grantId} AND revision = #{expectedRevision}")
    int revokeDocumentGrant(
            @Param("grantId")
            long grantId,
            @Param("expectedRevision")
            long expectedRevision
    );

    @Delete("DELETE FROM sys_user_role WHERE grant_id = #{grantId} AND revision = #{expectedRevision}")
    int revokeUserRoleGrant(
            @Param("grantId")
            long grantId,
            @Param("expectedRevision")
            long expectedRevision
    );

    @Insert("""
            INSERT INTO sys_authorization_review_event
                (source_kind, source_grant_id, source_revision, actor_user_id, operation_scope, request_id,
                 action, occurred_at, before_expires_at, after_expires_at, before_review_due_at, after_review_due_at)
            VALUES (#{sourceKind}, #{grantId}, #{revision}, #{actorUserId}, #{operationScope}, #{requestId},
                    #{action}, statement_timestamp(), #{beforeExpiresAt,jdbcType=TIMESTAMP_WITH_TIMEZONE},
                    #{afterExpiresAt,jdbcType=TIMESTAMP_WITH_TIMEZONE},
                    #{beforeReviewDueAt,jdbcType=TIMESTAMP_WITH_TIMEZONE},
                    #{afterReviewDueAt,jdbcType=TIMESTAMP_WITH_TIMEZONE})
            """)
    int appendReviewEvent(
            @Param("sourceKind")
            String sourceKind,
            @Param("grantId")
            long grantId,
            @Param("revision")
            long revision,
            @Param("actorUserId")
            long actorUserId,
            @Param("operationScope")
            String operationScope,
            @Param("requestId")
            String requestId,
            @Param("action")
            String action,
            @Param("beforeExpiresAt")
            OffsetDateTime beforeExpiresAt,
            @Param("afterExpiresAt")
            OffsetDateTime afterExpiresAt,
            @Param("beforeReviewDueAt")
            OffsetDateTime beforeReviewDueAt,
            @Param("afterReviewDueAt")
            OffsetDateTime afterReviewDueAt
    );
}

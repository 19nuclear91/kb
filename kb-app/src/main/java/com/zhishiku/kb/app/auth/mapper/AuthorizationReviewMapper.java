package com.zhishiku.kb.app.auth.mapper;

import com.zhishiku.kb.app.auth.model.AuthorizationReviewFilter;
import com.zhishiku.kb.app.auth.model.AuthorizationReviewRow;
import org.apache.ibatis.annotations.Arg;
import org.apache.ibatis.annotations.ConstructorArgs;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.time.OffsetDateTime;
import java.util.List;

/**
 * 复核清单只在 SQL 中读取当前有效管理范围，并为每条来源计算数据库时间状态。
 */
@Mapper
public interface AuthorizationReviewMapper {
    @Select("""
            <script>
            WITH current_grants AS (
                SELECT 1 AS source_rank, 'SPACE_ACL' AS authorization_type,
                       a.id AS grant_id, a.revision, a.space_id, NULL::bigint AS document_id,
                       NULL::bigint AS user_id, NULL::bigint AS role_id,
                       CASE a.principal_type WHEN 1 THEN 'USER' WHEN 2 THEN 'ROLE' WHEN 3 THEN 'DEPT' END
                           AS principal_type,
                       a.principal_id, a.permission, a.expires_at, a.review_due_at, a.last_reviewed_at,
                       FALSE AS revoked, TRUE AS resource_available, TRUE AS management_scope_current
                  FROM kb_space_acl a JOIN kb_space s ON s.id = a.space_id
                 WHERE #{f.includeSpaceAcls} = TRUE
                UNION ALL
                SELECT 2 AS source_rank, 'DOCUMENT_ACL' AS authorization_type,
                       a.id AS grant_id, a.revision, d.space_id, d.id AS document_id,
                       NULL::bigint AS user_id, NULL::bigint AS role_id,
                       CASE a.principal_type WHEN 1 THEN 'USER' WHEN 2 THEN 'ROLE' WHEN 3 THEN 'DEPT' END
                           AS principal_type,
                       a.principal_id, a.permission, a.expires_at, a.review_due_at, a.last_reviewed_at,
                       FALSE AS revoked, TRUE AS resource_available, TRUE AS management_scope_current
                  FROM kb_document_acl a JOIN kb_document d ON d.id = a.doc_id AND d.status &lt;&gt; 'deleted'
                 WHERE #{f.includeDocumentAcls} = TRUE
                UNION ALL
                SELECT 3 AS source_rank, 'USER_ROLE' AS authorization_type,
                       ur.grant_id, ur.revision, NULL::bigint AS space_id, NULL::bigint AS document_id,
                       ur.user_id, ur.role_id, NULL::text AS principal_type,
                       NULL::bigint AS principal_id, NULL::text AS permission,
                       ur.expires_at, ur.review_due_at, ur.last_reviewed_at,
                       FALSE AS revoked, TRUE AS resource_available,
                       EXISTS (SELECT 1 FROM sys_role_permission current_rp
                                WHERE current_rp.role_id = ur.role_id
                                  AND current_rp.permission IN
                                  <foreach collection="f.managementPermissionCodes" item="permission" open="(" separator="," close=")">
                                      #{permission}
                                  </foreach>) AS management_scope_current
                  FROM sys_user_role ur
                 WHERE #{f.includeRoleBindings} = TRUE
                   AND (
                       EXISTS (
                           SELECT 1 FROM sys_role_permission rp
                            WHERE rp.role_id = ur.role_id
                              AND rp.permission IN
                              <foreach collection="f.managementPermissionCodes" item="permission" open="(" separator="," close=")">
                                  #{permission}
                              </foreach>
                       )
                       OR EXISTS (
                           SELECT 1 FROM sys_authorization_review_event scope_event
                            WHERE scope_event.source_kind = 'USER_ROLE'
                              AND scope_event.source_grant_id = ur.grant_id
                       )
                   )
            ), revoked_grants AS (
                SELECT CASE e.source_kind WHEN 'SPACE_ACL' THEN 1 WHEN 'DOCUMENT_ACL' THEN 2 ELSE 3 END
                           AS source_rank,
                       e.source_kind AS authorization_type,
                       e.source_grant_id AS grant_id, e.source_revision AS revision,
                        CASE WHEN e.source_kind = 'SPACE_ACL'
                                  THEN COALESCE(NULLIF(review_snapshot.value -&gt;&gt; 'spaceId', '')::bigint,
                                                NULLIF(ia.after_state -&gt;&gt; 'spaceId', '')::bigint,
                                                NULLIF(ia.before_state -&gt;&gt; 'spaceId', '')::bigint, ia.target_id)
                             WHEN e.source_kind = 'DOCUMENT_ACL' THEN d.space_id END AS space_id,
                        CASE WHEN e.source_kind = 'DOCUMENT_ACL'
                             THEN COALESCE(NULLIF(review_snapshot.value -&gt;&gt; 'documentId', '')::bigint,
                                           NULLIF(ia.after_state -&gt;&gt; 'documentId', '')::bigint,
                                           NULLIF(ia.before_state -&gt;&gt; 'documentId', '')::bigint, ia.target_id) END
                            AS document_id,
                        CASE WHEN e.source_kind = 'USER_ROLE'
                             THEN COALESCE(NULLIF(review_snapshot.value -&gt;&gt; 'userId', '')::bigint,
                                           NULLIF(ia.after_state -&gt;&gt; 'userId', '')::bigint,
                                           NULLIF(ia.before_state -&gt;&gt; 'userId', '')::bigint, ia.target_id) END AS user_id,
                        CASE WHEN e.source_kind = 'USER_ROLE'
                             THEN COALESCE(NULLIF(review_snapshot.value -&gt;&gt; 'roleId', '')::bigint,
                                           NULLIF(ia.after_state -&gt;&gt; 'roleId', '')::bigint,
                                           NULLIF(ia.before_state -&gt;&gt; 'roleId', '')::bigint) END AS role_id,
                        CASE WHEN e.source_kind IN ('SPACE_ACL', 'DOCUMENT_ACL')
                             THEN CASE COALESCE(NULLIF(review_snapshot.value -&gt;&gt; 'principalType', ''),
                                                NULLIF(ia.after_state -&gt;&gt; 'principalType', ''),
                                                NULLIF(ia.before_state -&gt;&gt; 'principalType', ''),
                                                split_part(COALESCE(ia.after_state -&gt;&gt; 'principalKey',
                                                                    ia.before_state -&gt;&gt; 'principalKey'), ':', 1))
                                WHEN '1' THEN 'USER' WHEN '2' THEN 'ROLE' WHEN '3' THEN 'DEPT'
                                WHEN 'USER' THEN 'USER' WHEN 'ROLE' THEN 'ROLE' WHEN 'DEPT' THEN 'DEPT' END END
                           AS principal_type,
                        CASE WHEN e.source_kind IN ('SPACE_ACL', 'DOCUMENT_ACL')
                             THEN COALESCE(NULLIF(review_snapshot.value -&gt;&gt; 'principalId', '')::bigint,
                                           NULLIF(ia.after_state -&gt;&gt; 'principalId', '')::bigint,
                                           NULLIF(ia.before_state -&gt;&gt; 'principalId', '')::bigint,
                                           NULLIF(split_part(COALESCE(ia.after_state -&gt;&gt; 'principalKey',
                                                                      ia.before_state -&gt;&gt; 'principalKey'), ':', 2), '')::bigint,
                                           NULL::bigint) END
                           AS principal_id,
                        CASE WHEN e.source_kind IN ('SPACE_ACL', 'DOCUMENT_ACL')
                             THEN COALESCE(NULLIF(review_snapshot.value -&gt;&gt; 'permission', ''),
                                           NULLIF(ia.after_state -&gt;&gt; 'permission', ''),
                                           NULLIF(ia.before_state -&gt;&gt; 'permission', '')) END
                           AS permission,
                       e.before_expires_at AS expires_at,
                       e.before_review_due_at AS review_due_at,
                       COALESCE(NULLIF(review_snapshot.value -&gt;&gt; 'lastReviewedAt', '')::timestamptz,
                                NULLIF(ia.before_state -&gt;&gt; 'lastReviewedAt', '')::timestamptz) AS last_reviewed_at,
                       TRUE AS revoked,
                        CASE WHEN e.source_kind = 'SPACE_ACL'
                             THEN EXISTS (SELECT 1 FROM kb_space s
                                          WHERE s.id = COALESCE(
                                              NULLIF(review_snapshot.value -&gt;&gt; 'spaceId', '')::bigint,
                                              NULLIF(ia.after_state -&gt;&gt; 'spaceId', '')::bigint,
                                              NULLIF(ia.before_state -&gt;&gt; 'spaceId', '')::bigint, ia.target_id))
                            WHEN e.source_kind = 'DOCUMENT_ACL' THEN d.id IS NOT NULL
                             WHEN e.source_kind = 'USER_ROLE' THEN
                                 COALESCE(NULLIF(review_snapshot.value -&gt;&gt; 'roleId', '')::bigint,
                                          NULLIF(ia.after_state -&gt;&gt; 'roleId', '')::bigint,
                                          NULLIF(ia.before_state -&gt;&gt; 'roleId', '')::bigint) IS NOT NULL
                             ELSE FALSE END AS resource_available,
                       FALSE AS management_scope_current
                  FROM sys_authorization_review_event e
                  JOIN sys_identity_audit ia ON ia.operation_scope = e.operation_scope
                                             AND ia.request_id = e.request_id
                                             AND ia.status = 'SUCCESS'
                  LEFT JOIN LATERAL (
                      SELECT snapshot.value
                        FROM jsonb_array_elements(
                            CASE WHEN jsonb_typeof(ia.after_state -&gt; 'reviewGrants') = 'array'
                                 THEN ia.after_state -&gt; 'reviewGrants' ELSE '[]'::jsonb END
                        ) AS snapshot(value)
                       WHERE NULLIF(snapshot.value -&gt;&gt; 'grantId', '')::bigint = e.source_grant_id
                       LIMIT 1
                  ) review_snapshot ON TRUE
                  LEFT JOIN kb_document d ON e.source_kind = 'DOCUMENT_ACL'
                                         AND d.id = COALESCE(NULLIF(review_snapshot.value -&gt;&gt; 'documentId', '')::bigint,
                                                            NULLIF(ia.after_state -&gt;&gt; 'documentId', '')::bigint,
                                                            NULLIF(ia.before_state -&gt;&gt; 'documentId', '')::bigint,
                                                            ia.target_id)
                                         AND d.status &lt;&gt; 'deleted'
                 WHERE e.action = 'REVOKED'
                   AND ((e.source_kind = 'SPACE_ACL' AND #{f.includeSpaceAcls} = TRUE)
                     OR (e.source_kind = 'DOCUMENT_ACL' AND #{f.includeDocumentAcls} = TRUE)
                     OR (e.source_kind = 'USER_ROLE' AND #{f.includeRoleBindings} = TRUE))
            ), all_grants AS (
                SELECT * FROM current_grants
                UNION ALL
                SELECT * FROM revoked_grants
            ), visible_grants AS (
                SELECT g.*
                  FROM all_grants g
                 WHERE (
                       g.authorization_type = 'SPACE_ACL'
                       AND g.resource_available = TRUE
                       AND (#{f.globalSpaceManager} = TRUE
                         <if test="f.manageableSpaceIds != null and f.manageableSpaceIds.size() > 0">
                             OR g.space_id IN
                             <foreach collection="f.manageableSpaceIds" item="spaceId" open="(" separator="," close=")">
                                 #{spaceId}
                             </foreach>
                         </if>)
                       )
                    OR (g.authorization_type = 'DOCUMENT_ACL'
                       AND g.resource_available = TRUE
                       AND (#{f.globalSpaceManager} = TRUE
                         <if test="f.manageableSpaceIds != null and f.manageableSpaceIds.size() > 0">
                             OR g.space_id IN
                             <foreach collection="f.manageableSpaceIds" item="spaceId" open="(" separator="," close=")">
                                 #{spaceId}
                             </foreach>
                         </if>)
                       )
                    OR (g.authorization_type = 'USER_ROLE' AND #{f.includeRoleBindings} = TRUE
                        AND g.resource_available = TRUE)
            )
            SELECT g.source_rank, g.authorization_type, g.grant_id, g.revision, g.space_id,
                   g.document_id, g.user_id, g.role_id, g.principal_type, g.principal_id, g.permission,
                   g.expires_at, g.review_due_at, g.last_reviewed_at,
                   CASE WHEN g.revoked THEN 'REVOKED'
                        WHEN g.expires_at IS NOT NULL AND g.expires_at &lt;= statement_timestamp() THEN 'EXPIRED'
                        ELSE 'ACTIVE' END AS authorization_status,
                    CASE WHEN g.revoked OR (g.authorization_type = 'USER_ROLE'
                                             AND NOT g.management_scope_current) THEN 'NOT_EVALUATED'
                        WHEN g.review_due_at &lt;= statement_timestamp() THEN 'REVIEW_DUE'
                        WHEN g.review_due_at &lt;= statement_timestamp() + (#{f.upcomingWindowDays} * INTERVAL '1 day')
                          OR (g.expires_at IS NOT NULL AND g.expires_at &lt;= statement_timestamp()
                              + (#{f.upcomingWindowDays} * INTERVAL '1 day')) THEN 'UPCOMING_REVIEW'
                        WHEN g.last_reviewed_at IS NOT NULL THEN 'CONFIRMED'
                        ELSE 'PENDING' END AS review_status
              FROM visible_grants g
             WHERE TRUE
               <if test="f.authorizationType != null">AND g.authorization_type = #{f.authorizationType}</if>
               <if test="f.status != null">
                 AND CASE WHEN #{f.status} IN ('EXPIRED', 'REVOKED')
                          THEN CASE WHEN g.revoked THEN 'REVOKED'
                                    WHEN g.expires_at IS NOT NULL AND g.expires_at &lt;= statement_timestamp()
                                        THEN 'EXPIRED' ELSE 'ACTIVE' END
                         ELSE CASE WHEN g.revoked OR (g.authorization_type = 'USER_ROLE'
                                                      AND NOT g.management_scope_current) THEN 'NOT_EVALUATED'
                                    WHEN g.review_due_at &lt;= statement_timestamp() THEN 'REVIEW_DUE'
                                    WHEN g.review_due_at &lt;= statement_timestamp() + (#{f.upcomingWindowDays} * INTERVAL '1 day')
                                      OR (g.expires_at IS NOT NULL AND g.expires_at &lt;= statement_timestamp()
                                          + (#{f.upcomingWindowDays} * INTERVAL '1 day')) THEN 'UPCOMING_REVIEW'
                                    WHEN g.last_reviewed_at IS NOT NULL THEN 'CONFIRMED' ELSE 'PENDING' END
                     END = #{f.status}
               </if>
               <if test="f.afterGrantId != null">
                 AND (g.grant_id, g.source_rank) &gt; (#{f.afterGrantId}, #{f.afterSourceRank})
               </if>
             ORDER BY g.grant_id ASC, g.source_rank ASC
             LIMIT #{f.fetch}
            </script>
            """)
    @ConstructorArgs({
            @Arg(column = "source_rank", javaType = int.class),
            @Arg(column = "authorization_type", javaType = String.class),
            @Arg(column = "grant_id", javaType = long.class),
            @Arg(column = "revision", javaType = long.class),
            @Arg(column = "space_id", javaType = Long.class),
            @Arg(column = "document_id", javaType = Long.class),
            @Arg(column = "user_id", javaType = Long.class),
            @Arg(column = "role_id", javaType = Long.class),
            @Arg(column = "principal_type", javaType = String.class),
            @Arg(column = "principal_id", javaType = Long.class),
            @Arg(column = "permission", javaType = String.class),
            @Arg(column = "expires_at", javaType = OffsetDateTime.class),
            @Arg(column = "review_due_at", javaType = OffsetDateTime.class),
            @Arg(column = "last_reviewed_at", javaType = OffsetDateTime.class),
            @Arg(column = "authorization_status", javaType = String.class),
            @Arg(column = "review_status", javaType = String.class)
    })
    List<AuthorizationReviewRow> list(
            @Param("f")
            AuthorizationReviewFilter filter
    );
}
